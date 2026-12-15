import GRDB
import Shared
import UserNotifications
import XCTest
@testable import SleevesUp

/// Habit reminders on iOS: each habit's ladder planned by the shared `NudgePlan.planLadders` against
/// the in-memory record and ledger, one request per ring under a thread per habit, replanned after a
/// check-in, a check-out, a Snooze or a Skip today, settled into the ledger once each ring's instant
/// passes, cleaned out of Notification Center down to each still-ringing habit's newest ring, and left
/// out for a habit whose reminders are off or that is archived. All in UTC, from 09:00 on 2026-06-15.
@MainActor
final class HabitRemindersTests: XCTestCase {

    // 2026-06-15 00:00 UTC.
    private let jun15: Int64 = 1_781_481_600_000
    private let today = "2026-06-15"
    private let tomorrow = "2026-06-16"

    private var nowMs: Int64 = 0
    private var defaults: UserDefaults!
    private var center: FakeNotificationCenter!
    private var uuids = 0

    override func setUp() async throws {
        defaults = UserDefaults(suiteName: "HabitRemindersTests")!
        defaults.removePersistentDomain(forName: "HabitRemindersTests")
        nowMs = at(9)
        center = FakeNotificationCenter()
        uuids = 0
    }

    private struct Stores {
        let database: DatabaseQueue
        let reminders: HabitReminders
        let sessions: SessionStore
        let habits: HabitStore
        let settings: ReminderSettings
        let ledger: NudgeLedger
    }

    private func makeStores() throws -> Stores {
        let database = try RecordDatabase.openInMemory(nowMs: 0)
        let now = { [unowned self] in Clock.date(ms: self.nowMs) }
        let utc = { TimeZone(identifier: "UTC")! }
        let settings = ReminderSettings(defaults: defaults)
        let ledger = try NudgeLedger.openInMemory()
        let reminders = HabitReminders(
            record: database, ledger: ledger, settings: settings, center: center, now: now, zone: utc
        )
        let sessions = SessionStore(database: database, zones: SessionZones(defaults: defaults), now: now, zone: utc)
        let habits = HabitStore(database: database, now: now) { [unowned self] in
            uuids += 1
            return "uuid-\(uuids)"
        }
        try habits.reload()
        return Stores(database: database, reminders: reminders, sessions: sessions, habits: habits, settings: settings, ledger: ledger)
    }

    /// The instant `hours`:`minutes` UTC, `days` after 2026-06-15.
    private func at(_ hours: Int64, _ minutes: Int64 = 0, days: Int64 = 0) -> Int64 {
        jun15 + days * 86_400_000 + hours * 3_600_000 + minutes * 60_000
    }

    private func seedUuid(_ stores: Stores) throws -> String {
        try XCTUnwrap(stores.habits.active.first?.uuid)
    }

    private func uuid(_ stores: Stores, named name: String) throws -> String {
        try XCTUnwrap(stores.habits.active.first { $0.name == name }?.uuid)
    }

    /// `habitUuid`'s pending rings for `dateKey`, soonest first.
    private func rings(_ habitUuid: String, on dateKey: String) -> [UNNotificationRequest] {
        center.pending(forHabit: habitUuid).filter {
            $0.content.userInfo[NotificationKinds.dateKeyKey] as? String == dateKey
        }
    }

    /// The instant each pending ring of `habitUuid` on `dateKey` fires, read from its identifier.
    private func fireTimes(_ habitUuid: String, on dateKey: String) -> [Int64] {
        rings(habitUuid, on: dateKey).compactMap { $0.identifier.split(separator: "-").last.flatMap { Int64($0) } }
    }

    private func ringId(_ habitUuid: String, _ fireAtMs: Int64) -> String {
        HabitReminders.identifier(habitUuid: habitUuid, fireAtMs: fireAtMs)
    }

    // MARK: - The ladder

    func testTheFirstRingComesAtTheMinuteUnderTheHabitsName() throws {
        let stores = try makeStores()
        XCTAssertEqual(try stores.habits.rename(RecordDatabase.seedHabitId, to: "Gym"), .saved)
        try stores.reminders.replan()

        let uuid = try seedUuid(stores)
        let first = try XCTUnwrap(center.request(firingAfter: 3600))
        XCTAssertEqual(first.identifier, ringId(uuid, at(10)))
        XCTAssertTrue(first.content.title.hasPrefix("Gym: "), first.content.title)
        XCTAssertFalse(first.content.body.isEmpty)
        XCTAssertEqual(first.content.categoryIdentifier, NotificationKinds.habitReminder)
        XCTAssertEqual(first.content.userInfo[NotificationKinds.habitUuidKey] as? String, uuid)
        XCTAssertEqual(first.content.userInfo[NotificationKinds.dateKeyKey] as? String, today)
        XCTAssertEqual(center.threadIdentifier(of: first.identifier), "habit-\(uuid)")
    }

    func testAnUnnamedHabitTakesTheUnnamedTitle() throws {
        let stores = try makeStores()
        try stores.reminders.replan()
        let first = try XCTUnwrap(center.request(firingAfter: 3600))
        XCTAssertFalse(first.content.title.contains("%1$s"))
        XCTAssertFalse(first.content.title.contains(":"), first.content.title)
    }

    func testAnIgnoredLadderBacksOffUntilMidnight() throws {
        let stores = try makeStores()
        let uuid = try seedUuid(stores)
        stores.settings.setMinute(21 * 60, for: uuid)
        try stores.reminders.replan()

        // 21:00, then 10, 20, 40 and 60 minutes apart; nothing at or past midnight.
        XCTAssertEqual(fireTimes(uuid, on: today), [at(21), at(21, 10), at(21, 30), at(22, 10), at(23, 10)])
        let todays = rings(uuid, on: today)
        XCTAssertEqual(Set(todays.map(\.content.title)).count, 1, "one wording a day")
        XCTAssertEqual(Set(todays.map(\.content.body)).count, 1, "one wording a day")
        XCTAssertEqual(Set(todays.map { $0.content.threadIdentifier }), ["habit-\(uuid)"])
    }

    func testAReplanAfterRingsLeftAloneContinuesTheBackOff() throws {
        let stores = try makeStores()
        let uuid = try seedUuid(stores)
        try stores.reminders.replan()

        // 10:00, 10:10 and 10:30 have rung unanswered (a Clear runs no code), so the next waits 40 minutes.
        nowMs = at(10, 35)
        try stores.reminders.replan()
        XCTAssertEqual(try stores.ledger.rings(habitUuid: uuid, sinceMs: jun15).map(\.at), [at(10), at(10, 10), at(10, 30)])
        XCTAssertEqual(fireTimes(uuid, on: today).prefix(3), [at(11, 10), at(12, 10), at(13, 10)])
    }

    func testARingPastItsInstantSettlesAndLaterRingsKeepTheWording() throws {
        let stores = try makeStores()
        let uuid = try seedUuid(stores)
        try stores.reminders.replan()
        let shown = try XCTUnwrap(center.pending[ringId(uuid, at(10))])

        nowMs = at(10, 5)
        try stores.reminders.replan()
        XCTAssertNil(center.pending[ringId(uuid, at(10))], "a ring past its instant is not planned again")
        XCTAssertEqual(try stores.ledger.rings(habitUuid: uuid, sinceMs: jun15).map(\.at), [at(10)])
        let later = rings(uuid, on: today)
        XCTAssertEqual(later.first?.identifier, ringId(uuid, at(10, 10)), "one snooze length after the ring")
        XCTAssertTrue(later.allSatisfy { $0.content.title == shown.content.title && $0.content.body == shown.content.body })
    }

    func testTomorrowsWordingMovesOn() throws {
        let stores = try makeStores()
        let uuid = try seedUuid(stores)
        try stores.reminders.replan()
        let shownTitle = try XCTUnwrap(center.pending[ringId(uuid, at(10))]?.content.title)

        nowMs = at(10, 5)
        try stores.reminders.replan()
        let tomorrowsFirst = try XCTUnwrap(center.pending[ringId(uuid, at(10, days: 1))])
        XCTAssertNotEqual(tomorrowsFirst.content.title, shownTitle, "a shown title waits its turn")
    }

    func testRemindersOffOrArchivedPlanNothing() throws {
        let stores = try makeStores()
        XCTAssertEqual(try stores.habits.rename(RecordDatabase.seedHabitId, to: "Gym"), .saved)
        XCTAssertEqual(try stores.habits.create(name: "Reading"), .saved)
        XCTAssertEqual(try stores.habits.create(name: "Guitar"), .saved)
        stores.settings.setOn(false, for: try uuid(stores, named: "Reading"))
        XCTAssertEqual(try stores.habits.archive(3), .archived)
        try stores.reminders.replan()

        let titles = center.pending.values.map(\.content.title)
        XCTAssertTrue(titles.allSatisfy { $0.hasPrefix("Gym: ") }, "\(Set(titles))")
        // One habit: 14 first rings and today's and tomorrow's backed-off ladders, 15 re-rings each.
        XCTAssertEqual(titles.count, 44)
    }

    func testALateMinuteIsKeptAndRingsAtIt() throws {
        let stores = try makeStores()
        let uuid = try seedUuid(stores)
        stores.settings.setMinute(23 * 60, for: uuid)
        XCTAssertEqual(stores.settings.minute(uuid), 23 * 60)
        try stores.reminders.replan()
        XCTAssertNotNil(center.request(firingAfter: 14 * 3600), "23:00 today, fourteen hours from 09:00")
    }

    func testTheDaysLastMinuteRingsOnce() throws {
        let stores = try makeStores()
        let uuid = try seedUuid(stores)
        stores.settings.setMinute(23 * 60 + 59, for: uuid)
        try stores.reminders.replan()
        XCTAssertEqual(fireTimes(uuid, on: today), [at(23, 59)])
    }

    // MARK: - Answers

    func testSnoozeReanchorsTheLadderToTheTap() throws {
        let stores = try makeStores()
        let uuid = try seedUuid(stores)
        stores.settings.setSnoozeMinutes(15, for: uuid)
        try stores.reminders.replan()
        XCTAssertEqual(fireTimes(uuid, on: today).prefix(2), [at(10), at(10, 15)])

        nowMs = at(10, 3)
        try stores.reminders.respond(.snooze, habitUuid: uuid, ringDateKey: today)
        XCTAssertEqual(fireTimes(uuid, on: today).prefix(2), [at(10, 18), at(10, 33)])
    }

    func testSkipTodayClearsTodayAndKeepsTomorrow() throws {
        let stores = try makeStores()
        let uuid = try seedUuid(stores)
        try stores.reminders.replan()

        nowMs = at(10, 3)
        try stores.reminders.respond(.skip, habitUuid: uuid, ringDateKey: today)
        XCTAssertTrue(rings(uuid, on: today).isEmpty)
        XCTAssertEqual(fireTimes(uuid, on: tomorrow).first, at(10, days: 1))
        XCTAssertTrue(center.removedDelivered.contains(ringId(uuid, at(10))), "the skipped ring leaves Notification Center")
        XCTAssertNotNil(try stores.ledger.lastResponse(habitUuid: uuid, response: .skip, sinceMs: jun15))
    }

    func testAResponseToYesterdaysRingIsIgnored() throws {
        let stores = try makeStores()
        let uuid = try seedUuid(stores)
        try stores.reminders.replan()

        nowMs = at(10, 3)
        try stores.reminders.respond(.skip, habitUuid: uuid, ringDateKey: "2026-06-14")
        XCTAssertNil(try stores.ledger.lastResponse(habitUuid: uuid, response: .skip, sinceMs: 0))
        XCTAssertEqual(fireTimes(uuid, on: today).first, at(10, 10), "today's ladder rings on")
    }

    /// A ring planned just past midnight, then a westward zone change, carries tomorrow's date while
    /// today's ladder already counts it; dropping its Skip today would leave the ladder ringing.
    func testAResponseToALaterDaysRingCountsAsTodays() throws {
        let stores = try makeStores()
        let uuid = try seedUuid(stores)
        try stores.reminders.replan()

        nowMs = at(10, 3)
        try stores.reminders.respond(.skip, habitUuid: uuid, ringDateKey: tomorrow)
        XCTAssertNotNil(try stores.ledger.lastResponse(habitUuid: uuid, response: .skip, sinceMs: jun15))
        XCTAssertTrue(rings(uuid, on: today).isEmpty, "today's ladder stops")
        XCTAssertEqual(fireTimes(uuid, on: tomorrow).first, at(10, days: 1))
    }

    func testACheckInRemovesEveryRingTodayAndCleansDeliveredOnes() throws {
        let stores = try makeStores()
        let uuid = try seedUuid(stores)
        try stores.reminders.replan()

        nowMs = at(10, 35)
        try stores.reminders.replan()
        XCTAssertTrue(center.removedDelivered.contains(ringId(uuid, at(10))))
        XCTAssertTrue(center.removedDelivered.contains(ringId(uuid, at(10, 10))))
        XCTAssertFalse(center.removedDelivered.contains(ringId(uuid, at(10, 30))), "the newest ring stays")

        _ = try stores.sessions.checkIn()
        try stores.reminders.replan()
        XCTAssertTrue(rings(uuid, on: today).isEmpty)
        XCTAssertTrue(center.removedDelivered.contains(ringId(uuid, at(10, 30))))
        XCTAssertEqual(fireTimes(uuid, on: tomorrow).first, at(10, days: 1))
    }

    // MARK: - The Hold

    /// Gym checks in at 09:00 and stays; Reading's reminder is at 12:00.
    private func heldStores() throws -> (Stores, reading: String) {
        let stores = try makeStores()
        XCTAssertEqual(try stores.habits.rename(RecordDatabase.seedHabitId, to: "Gym"), .saved)
        XCTAssertEqual(try stores.habits.create(name: "Reading"), .saved)
        let reading = try uuid(stores, named: "Reading")
        stores.settings.setMinute(12 * 60, for: reading)
        XCTAssertEqual(try stores.sessions.checkIn(), .opened)
        return (stores, reading)
    }

    func testAHeldHabitKeepsItsFirstRingAndDropsReRings() throws {
        let (stores, reading) = try heldStores()
        try stores.reminders.replan()
        XCTAssertEqual(fireTimes(reading, on: today), [at(12)], "the first ring still comes, and nothing after it")

        nowMs = at(12, 5)
        try stores.reminders.replan()
        XCTAssertTrue(rings(reading, on: today).isEmpty)
        XCTAssertEqual(fireTimes(reading, on: tomorrow).first, at(12, days: 1))
        XCTAssertTrue(rings(try seedUuid(stores), on: today).isEmpty, "the habit checked in to is done")
    }

    func testTheLadderResumesOneIntervalAfterTheOtherCheckOut() throws {
        let (stores, reading) = try heldStores()
        try stores.reminders.replan()
        nowMs = at(12, 5)
        try stores.reminders.replan()

        nowMs = at(12, 30)
        XCTAssertNotNil(try stores.sessions.checkOut())
        try stores.reminders.replan()
        XCTAssertEqual(fireTimes(reading, on: today).first, at(12, 40))
    }

    func testAnEarlierDaysOpenSessionHoldsNothing() throws {
        let stores = try makeStores()
        XCTAssertEqual(try stores.habits.rename(RecordDatabase.seedHabitId, to: "Gym"), .saved)
        XCTAssertEqual(try stores.habits.create(name: "Reading"), .saved)
        let reading = try uuid(stores, named: "Reading")
        stores.settings.setMinute(12 * 60, for: reading)
        nowMs = at(22, days: -1)
        XCTAssertEqual(try stores.sessions.checkIn(), .opened)

        nowMs = at(9)
        try stores.reminders.replan()
        nowMs = at(12, 5)
        try stores.reminders.replan()
        XCTAssertEqual(fireTimes(reading, on: today).first, at(12, 10))
        XCTAssertFalse(rings(try seedUuid(stores), on: today).isEmpty, "yesterday's session is not today's")
    }

    // MARK: - The budget

    func testHabitRequestsNeverExceedTheBudget() throws {
        let stores = try makeStores()
        for name in ["Reading", "Guitar", "Running"] {
            XCTAssertEqual(try stores.habits.create(name: name), .saved)
        }
        try stores.reminders.replan()
        XCTAssertLessThanOrEqual(center.pending.count, Int(NudgePlan.shared.BUDGET))
        // A replan replaces rather than adds.
        nowMs = at(10, 25)
        try stores.reminders.replan()
        XCTAssertLessThanOrEqual(center.pending.count, Int(NudgePlan.shared.BUDGET))
    }

    func testFiveHabitsShareTheBudget() throws {
        let stores = try makeStores()
        for name in ["Reading", "Guitar", "Running", "Writing"] {
            XCTAssertEqual(try stores.habits.create(name: name), .saved)
        }
        for (index, habit) in stores.habits.active.enumerated() {
            stores.settings.setMinute((10 + index) * 60, for: habit.uuid)
        }
        try stores.reminders.replan()

        XCTAssertEqual(center.pending.count, Int(NudgePlan.shared.BUDGET))
        for habit in stores.habits.active {
            let all = center.pending(forHabit: habit.uuid)
            let days = Set(all.compactMap { $0.content.userInfo[NotificationKinds.dateKeyKey] as? String })
            XCTAssertEqual(days.count, 5, "five days of first rings for \(habit.uuid)")
            XCTAssertGreaterThanOrEqual(rings(habit.uuid, on: today).count, 6, "a first ring and five re-rings")
        }
    }

    // MARK: - The cut

    /// Five habits at 10:00 to 14:00, each with the default snooze length.
    private func fiveHabits() throws -> Stores {
        let stores = try makeStores()
        for name in ["Reading", "Guitar", "Running", "Writing"] {
            XCTAssertEqual(try stores.habits.create(name: name), .saved)
        }
        for (index, habit) in stores.habits.active.enumerated() {
            stores.settings.setMinute((10 + index) * 60, for: habit.uuid)
        }
        return stores
    }

    func testReplanStoresTheCutInTheLedger() throws {
        let stores = try makeStores()
        try stores.reminders.replan()
        // One habit's 14 first rings and both backed-off ladders, 15 re-rings each, fit in the budget.
        XCTAssertNil(try stores.ledger.planCutMs())
    }

    func testReplanStoresFiveHabitsCutInTheLedger() throws {
        let stores = try fiveHabits()
        try stores.reminders.replan()
        // 25 first rings leave 27 re-rings, shared round-robin; the first left out is at 15:10.
        XCTAssertEqual(try stores.ledger.planCutMs(), at(15, 10))
    }

    func testReplanReportsTheCut() throws {
        let stores = try fiveHabits()
        XCTAssertEqual(try stores.reminders.replan(), at(15, 10))
        nowMs = at(10, 3)
        let cut = try stores.reminders.respond(.snooze, habitUuid: try seedUuid(stores), ringDateKey: today)
        XCTAssertNotNil(cut)
        XCTAssertEqual(cut, try stores.ledger.planCutMs())
    }

    // MARK: - Notification Center

    func testOneZeroIdentifiersAreRemovedByTheFirstReplan() throws {
        let queue = try DatabaseQueue()
        try NudgeLedger.migrator.migrate(queue, upTo: "v1")
        let stores = try makeStores()
        let uuid = try seedUuid(stores)
        let pendingIds = (0..<3).map { HabitReminders.dayIdentifier(habitUuid: uuid, dateKey: "2026-06-1\(5 + $0)") }
        try queue.write { db in
            for (offset, identifier) in pendingIds.enumerated() {
                try db.execute(
                    sql: "INSERT INTO planned (identifier, habit_uuid, fire_at, title_key, body_key) VALUES (?, ?, ?, ?, ?)",
                    arguments: [identifier, uuid, at(10, days: Int64(offset)), "steady.t1", "steady.b1"]
                )
            }
            try db.execute(
                sql: "INSERT INTO shown (habit_uuid, at, title_key, body_key) VALUES (?, ?, ?, ?)",
                arguments: [uuid, at(10, days: -1), "steady.t2", "steady.b2"]
            )
        }
        for identifier in pendingIds {
            center.add(UNNotificationRequest(identifier: identifier, content: UNNotificationContent(), trigger: nil))
        }
        let reminders = HabitReminders(
            record: stores.database,
            ledger: try NudgeLedger.open(queue), settings: stores.settings, center: center,
            now: { [unowned self] in Clock.date(ms: self.nowMs) }, zone: { TimeZone(identifier: "UTC")! }
        )
        try reminders.replan()

        for identifier in pendingIds { XCTAssertNil(center.pending[identifier], identifier) }
        XCTAssertTrue(center.removedDelivered.contains(HabitReminders.dayIdentifier(habitUuid: uuid, dateKey: "2026-06-14")))
        XCTAssertEqual(center.pending.count, 44, "one habit's plan, as in testRemindersOffOrArchivedPlanNothing")
    }

    func testEarlierDaysDeliveredRingsAreCleaned() throws {
        let stores = try makeStores()
        let uuid = try seedUuid(stores)
        try stores.reminders.replan()
        nowMs = at(10, 35)
        try stores.reminders.replan()

        nowMs = at(9, days: 1)
        try stores.reminders.replan()
        for ring in [at(10), at(10, 10), at(10, 30)] {
            XCTAssertTrue(center.removedDelivered.contains(ringId(uuid, ring)), "\(ring)")
        }
    }

    // MARK: - Shared minutes

    func testSharedMinutesAreResolvedOldestFirst() throws {
        let stores = try makeStores()
        XCTAssertEqual(try stores.habits.create(name: "Reading"), .saved)
        XCTAssertEqual(try stores.habits.create(name: "Guitar"), .saved)
        try stores.reminders.replan()

        XCTAssertEqual(stores.habits.active.map { stores.settings.minute($0.uuid) }, [10 * 60, 10 * 60 + 15, 9 * 60 + 45])
    }
}
