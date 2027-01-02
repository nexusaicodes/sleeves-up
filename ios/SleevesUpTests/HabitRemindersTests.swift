import GRDB
import Shared
import UserNotifications
import XCTest
@testable import SleevesUp

/// Habit reminders on iOS: each habit's ladder planned by the shared `NudgePlan.planLadders` against
/// an in-memory record, one request per ring under a thread per habit, replanned after a
/// check-in, a check-out, a Snooze or a Skip today, settled into the record as shown once each ring's instant
/// passes, cleaned out of Notification Center down to each still-ringing habit's newest ring, and left
/// out for a habit whose reminders are off or that is archived. All in UTC, from 09:00 on 2026-06-15.
@MainActor
final class HabitRemindersTests: XCTestCase {

    // 2026-06-15 00:00 UTC.
    private let jun15: Int64 = 1_781_481_600_000
    private let today = "2026-06-15"
    private let tomorrow = "2026-06-16"

    private var nowMs: Int64 = 0
    private var center: FakeNotificationCenter!

    override func setUp() async throws {
        nowMs = at(9)
        center = FakeNotificationCenter()
    }

    private struct Stores {
        let record: RecordStores
        let reminders: HabitReminders
        let sessions: SessionStore
        let habits: HabitStore
        let plan: ReminderPlan
    }

    private func makeStores() throws -> Stores {
        let now = { [unowned self] in Clock.date(ms: self.nowMs) }
        let utc = { TimeZone(identifier: "UTC")! }
        let record = try RecordStores.inMemory(now: now)
        let plan = try ReminderPlan.inMemory()
        self.plan = plan
        let reminders = HabitReminders(stores: record, plan: plan, center: center, now: now, zone: utc)
        let habits = HabitStore(stores: record, now: now)
        try habits.reload()
        let sessions = SessionStore(stores: record, now: now, zone: utc, habitId: habits.active.first?.id)
        return Stores(record: record, reminders: reminders, sessions: sessions, habits: habits, plan: plan)
    }

    private var plan: ReminderPlan!

    /// The instants `habitId`'s rings of `day` were recorded as shown.
    private func shownAt(_ stores: Stores, _ habitId: String, on day: String = "2026-06-15") throws -> [Int64] {
        try events(stores, habitId, on: day).filter { $0.kind == .shown }.map(\.occurredAt)
    }

    private func events(_ stores: Stores, _ habitId: String, on day: String = "2026-06-15") throws -> [NudgeEventRow] {
        try stores.record.database.read { try Nudges.events($0, habitId: habitId, day: day) }
    }

    /// The instant `hours`:`minutes` UTC, `days` after 2026-06-15.
    private func at(_ hours: Int64, _ minutes: Int64 = 0, days: Int64 = 0) -> Int64 {
        jun15 + days * 86_400_000 + hours * 3_600_000 + minutes * 60_000
    }

    private func seedId(_ stores: Stores) throws -> String {
        try XCTUnwrap(stores.habits.active.first?.id)
    }

    private func habitId(_ stores: Stores, named name: String) throws -> String {
        try XCTUnwrap(stores.habits.active.first { $0.name == name }?.id)
    }

    /// `habitId`'s pending rings for `day`, soonest first.
    private func rings(_ habitId: String, on day: String) -> [UNNotificationRequest] {
        center.pending(forHabit: habitId).filter {
            $0.content.userInfo[NotificationKinds.dateKeyKey] as? String == day
        }
    }

    /// The instant each planned ring of `habitId` on `day` fires, each checked to be pending.
    private func fireTimes(_ habitId: String, on day: String) throws -> [Int64] {
        let planned = try plan.rings().filter { $0.habitId == habitId && $0.day == day }
        XCTAssertEqual(
            planned.map { HabitReminders.identifier(habitId: habitId, day: day, step: $0.step) },
            rings(habitId, on: day).map(\.identifier)
        )
        return planned.map(\.fireAt)
    }

    private func ringId(_ habitId: String, _ step: Int, on day: String = "2026-06-15") -> String {
        HabitReminders.identifier(habitId: habitId, day: day, step: step)
    }

    // MARK: - The ladder

    func testTheFirstRingComesAtTheMinuteUnderTheHabitsName() throws {
        let stores = try makeStores()
        assertSaved(try stores.habits.rename(try seedId(stores), to: "Gym"))
        try stores.reminders.replan()

        let id = try seedId(stores)
        let first = try XCTUnwrap(center.request(firingAfter: 3600))
        XCTAssertEqual(first.identifier, ringId(id, 0))
        XCTAssertTrue(first.content.title.hasPrefix("Gym: "), first.content.title)
        XCTAssertFalse(first.content.body.isEmpty)
        XCTAssertEqual(first.content.categoryIdentifier, NotificationKinds.habitReminder)
        XCTAssertEqual(first.content.userInfo[NotificationKinds.habitIdKey] as? String, id)
        XCTAssertEqual(first.content.userInfo[NotificationKinds.dateKeyKey] as? String, today)
        XCTAssertEqual(center.threadIdentifier(of: first.identifier), "habit-\(id)")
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
        let id = try seedId(stores)
        try stores.habits.setReminder(id, in: stores.record, minute: 21 * 60)
        try stores.reminders.replan()

        // 21:00, then 10, 20, 40 and 60 minutes apart; nothing at or past midnight.
        XCTAssertEqual(try fireTimes(id, on: today), [at(21), at(21, 10), at(21, 30), at(22, 10), at(23, 10)])
        let todays = rings(id, on: today)
        XCTAssertEqual(Set(todays.map(\.content.title)).count, 1, "one wording a day")
        XCTAssertEqual(Set(todays.map(\.content.body)).count, 1, "one wording a day")
        XCTAssertEqual(Set(todays.map { $0.content.threadIdentifier }), ["habit-\(id)"])
    }

    func testAReplanAfterRingsLeftAloneContinuesTheBackOff() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.reminders.replan()

        // 10:00, 10:10 and 10:30 have rung unanswered (a Clear runs no code), so the next waits 40 minutes.
        nowMs = at(10, 35)
        try stores.reminders.replan()
        XCTAssertEqual(try shownAt(stores, id), [at(10), at(10, 10), at(10, 30)])
        XCTAssertEqual(try fireTimes(id, on: today).prefix(3), [at(11, 10), at(12, 10), at(13, 10)])
    }

    func testARingPastItsInstantSettlesAndLaterRingsKeepTheWording() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.reminders.replan()
        let shown = try XCTUnwrap(center.pending[ringId(id, 0)])

        nowMs = at(10, 5)
        try stores.reminders.replan()
        XCTAssertNil(center.pending[ringId(id, 0)], "a ring past its instant is not planned again")
        XCTAssertEqual(try shownAt(stores, id), [at(10)])
        let later = rings(id, on: today)
        XCTAssertEqual(later.first?.identifier, ringId(id, 1), "one snooze length after the ring")
        XCTAssertTrue(
            later.allSatisfy { $0.content.title == shown.content.title && $0.content.body == shown.content.body }
        )
    }

    func testTomorrowsWordingMovesOn() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.reminders.replan()
        let shownTitle = try XCTUnwrap(center.pending[ringId(id, 0)]?.content.title)

        nowMs = at(10, 5)
        try stores.reminders.replan()
        let tomorrowsFirst = try XCTUnwrap(center.pending[ringId(id, 0, on: tomorrow)])
        XCTAssertNotEqual(tomorrowsFirst.content.title, shownTitle, "a shown title waits its turn")
    }

    func testRemindersOffOrArchivedPlanNothing() throws {
        let stores = try makeStores()
        assertSaved(try stores.habits.rename(try seedId(stores), to: "Gym"))
        assertSaved(try stores.habits.create(name: "Reading"))
        assertSaved(try stores.habits.create(name: "Guitar"))
        stores.record.settings.setRemindersOn(false, for: try habitId(stores, named: "Reading"))
        XCTAssertEqual(try stores.habits.archive(try habitId(stores, named: "Guitar")), .archived)
        try stores.reminders.replan()

        let titles = center.pending.values.map(\.content.title)
        XCTAssertTrue(titles.allSatisfy { $0.hasPrefix("Gym: ") }, "\(Set(titles))")
        // One habit: 14 first rings and today's and tomorrow's backed-off ladders, 15 re-rings each.
        XCTAssertEqual(titles.count, 44)
    }

    func testALateMinuteIsKeptAndRingsAtIt() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.habits.setReminder(id, in: stores.record, minute: 23 * 60)
        try stores.reminders.replan()
        XCTAssertNotNil(center.request(firingAfter: 14 * 3600), "23:00 today, fourteen hours from 09:00")
    }

    func testTheDaysLastMinuteRingsOnce() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.habits.setReminder(id, in: stores.record, minute: 23 * 60 + 59)
        try stores.reminders.replan()
        XCTAssertEqual(try fireTimes(id, on: today), [at(23, 59)])
    }

    // MARK: - Answers

    func testSnoozeReanchorsTheLadderToTheTap() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.habits.setReminder(id, in: stores.record, snoozeMinutes: 15)
        try stores.reminders.replan()
        XCTAssertEqual(try fireTimes(id, on: today).prefix(2), [at(10), at(10, 15)])

        nowMs = at(10, 3)
        try stores.reminders.respond(.snoozed, habitId: id, ringDay: today, step: 0)
        XCTAssertEqual(try fireTimes(id, on: today).prefix(2), [at(10, 18), at(10, 33)])
    }

    func testSkipTodayClearsTodayAndKeepsTomorrow() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.reminders.replan()

        nowMs = at(10, 3)
        try stores.reminders.respond(.skipped, habitId: id, ringDay: today, step: 0)
        XCTAssertTrue(rings(id, on: today).isEmpty)
        XCTAssertEqual(try fireTimes(id, on: tomorrow).first, at(10, days: 1))
        XCTAssertTrue(center.removedDelivered.contains(ringId(id, 0)), "the skipped ring leaves Notification Center")
        XCTAssertTrue(try events(stores, id).contains { $0.kind == .skipped })
    }

    func testAResponseToYesterdaysRingIsIgnored() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.reminders.replan()

        nowMs = at(10, 3)
        try stores.reminders.respond(.skipped, habitId: id, ringDay: "2026-06-14", step: 0)
        XCTAssertFalse(try events(stores, id).contains { $0.kind == .skipped })
        XCTAssertEqual(try fireTimes(id, on: today).first, at(10, 10), "today's ladder rings on")
    }

    /// A ring planned just past midnight, then a westward zone change, carries tomorrow's date while
    /// today's ladder already counts it; dropping its Skip today would leave the ladder ringing.
    func testAResponseToALaterDaysRingCountsAsTodays() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.reminders.replan()

        nowMs = at(10, 3)
        try stores.reminders.respond(.skipped, habitId: id, ringDay: tomorrow, step: 0)
        XCTAssertTrue(try events(stores, id).contains { $0.kind == .skipped })
        XCTAssertTrue(rings(id, on: today).isEmpty, "today's ladder stops")
        XCTAssertEqual(try fireTimes(id, on: tomorrow).first, at(10, days: 1))
    }

    func testACheckInRemovesEveryRingTodayAndCleansDeliveredOnes() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.reminders.replan()

        nowMs = at(10, 35)
        try stores.reminders.replan()
        XCTAssertTrue(center.removedDelivered.contains(ringId(id, 0)))
        XCTAssertTrue(center.removedDelivered.contains(ringId(id, 1)))
        XCTAssertFalse(center.removedDelivered.contains(ringId(id, 2)), "the newest ring stays")

        _ = try stores.sessions.checkIn()
        try stores.reminders.replan()
        XCTAssertTrue(rings(id, on: today).isEmpty)
        XCTAssertTrue(center.removedDelivered.contains(ringId(id, 2)))
        XCTAssertEqual(try fireTimes(id, on: tomorrow).first, at(10, days: 1))
    }

    // MARK: - The Hold

    /// Gym checks in at 09:00 and stays; Reading's reminder is at 12:00.
    private func heldStores() throws -> (Stores, reading: String) {
        let stores = try makeStores()
        assertSaved(try stores.habits.rename(try seedId(stores), to: "Gym"))
        assertSaved(try stores.habits.create(name: "Reading"))
        let reading = try habitId(stores, named: "Reading")
        try stores.habits.setReminder(reading, in: stores.record, minute: 12 * 60)
        XCTAssertEqual(try stores.sessions.checkIn(), .opened)
        return (stores, reading)
    }

    func testAHeldHabitKeepsItsFirstRingAndDropsReRings() throws {
        let (stores, reading) = try heldStores()
        try stores.reminders.replan()
        XCTAssertEqual(try fireTimes(reading, on: today), [at(12)], "the first ring still comes, and nothing after it")

        nowMs = at(12, 5)
        try stores.reminders.replan()
        XCTAssertTrue(rings(reading, on: today).isEmpty)
        XCTAssertEqual(try fireTimes(reading, on: tomorrow).first, at(12, days: 1))
        XCTAssertTrue(rings(try seedId(stores), on: today).isEmpty, "the habit checked in to is done")
    }

    func testTheLadderResumesOneIntervalAfterTheOtherCheckOut() throws {
        let (stores, reading) = try heldStores()
        try stores.reminders.replan()
        nowMs = at(12, 5)
        try stores.reminders.replan()

        nowMs = at(12, 30)
        XCTAssertNotNil(try stores.sessions.checkOut())
        try stores.reminders.replan()
        XCTAssertEqual(try fireTimes(reading, on: today).first, at(12, 40))
    }

    func testAnEarlierDaysOpenSessionHoldsNothing() throws {
        let stores = try makeStores()
        assertSaved(try stores.habits.rename(try seedId(stores), to: "Gym"))
        assertSaved(try stores.habits.create(name: "Reading"))
        let reading = try habitId(stores, named: "Reading")
        try stores.habits.setReminder(reading, in: stores.record, minute: 12 * 60)
        nowMs = at(22, days: -1)
        XCTAssertEqual(try stores.sessions.checkIn(), .opened)

        nowMs = at(9)
        try stores.reminders.replan()
        nowMs = at(12, 5)
        try stores.reminders.replan()
        XCTAssertEqual(try fireTimes(reading, on: today).first, at(12, 10))
        XCTAssertFalse(rings(try seedId(stores), on: today).isEmpty, "yesterday's session is not today's")
    }

    // MARK: - The budget

    func testHabitRequestsNeverExceedTheBudget() throws {
        let stores = try makeStores()
        for name in ["Reading", "Guitar", "Running"] {
            assertSaved(try stores.habits.create(name: name))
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
            assertSaved(try stores.habits.create(name: name))
        }
        for (index, habit) in stores.habits.active.enumerated() {
            try stores.habits.setReminder(habit.id, in: stores.record, minute: (10 + index) * 60)
        }
        try stores.reminders.replan()

        XCTAssertEqual(center.pending.count, Int(NudgePlan.shared.BUDGET))
        for habit in stores.habits.active {
            let all = center.pending(forHabit: habit.id)
            let days = Set(all.compactMap { $0.content.userInfo[NotificationKinds.dateKeyKey] as? String })
            XCTAssertEqual(days.count, 5, "five days of first rings for \(habit.id)")
            XCTAssertGreaterThanOrEqual(rings(habit.id, on: today).count, 6, "a first ring and five re-rings")
        }
    }

    // MARK: - The cut

    /// Five habits at 10:00 to 14:00, each with the default snooze length.
    private func fiveHabits() throws -> Stores {
        let stores = try makeStores()
        for name in ["Reading", "Guitar", "Running", "Writing"] {
            assertSaved(try stores.habits.create(name: name))
        }
        for (index, habit) in stores.habits.active.enumerated() {
            try stores.habits.setReminder(habit.id, in: stores.record, minute: (10 + index) * 60)
        }
        return stores
    }

    func testReplanStoresTheCut() throws {
        let stores = try makeStores()
        try stores.reminders.replan()
        // One habit's 14 first rings and both backed-off ladders, 15 re-rings each, fit in the budget.
        XCTAssertNil(try stores.plan.cutMs())
    }

    func testReplanStoresFiveHabitsCut() throws {
        let stores = try fiveHabits()
        try stores.reminders.replan()
        // 25 first rings leave 27 re-rings, shared round-robin; the first left out is at 15:10.
        XCTAssertEqual(try stores.plan.cutMs(), at(15, 10))
    }

    func testReplanReportsTheCut() throws {
        let stores = try fiveHabits()
        XCTAssertEqual(try stores.reminders.replan(), at(15, 10))
        nowMs = at(10, 3)
        let cut = try stores.reminders.respond(.snoozed, habitId: try seedId(stores), ringDay: today, step: 0)
        XCTAssertNotNil(cut)
        XCTAssertEqual(cut, try stores.plan.cutMs())
    }

    // MARK: - Notification Center

    func testEarlierDaysDeliveredRingsAreCleaned() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.reminders.replan()
        nowMs = at(10, 35)
        try stores.reminders.replan()

        nowMs = at(9, days: 1)
        try stores.reminders.replan()
        for step in 0...2 {
            XCTAssertTrue(center.removedDelivered.contains(ringId(id, step)), "\(step)")
        }
    }

    // MARK: - The record

    func testASettledRingIsRecordedOnceWithItsWording() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.reminders.replan()
        let planned = try XCTUnwrap(try stores.plan.rings().first { $0.habitId == id })

        nowMs = at(10, 5)
        try stores.reminders.replan()
        try stores.reminders.replan()

        let shown = try events(stores, id)
        XCTAssertEqual(shown.map(\.step), [0])
        XCTAssertEqual(shown.first?.titleKey, planned.titleKey)
        XCTAssertEqual(shown.first?.bodyKey, planned.bodyKey)
        XCTAssertEqual(shown.first?.deviceId, stores.record.device.deviceId)
    }

    /// The tap comes before any replan has settled the ring, and is still recorded against it.
    func testATapSettlesItsRingFirst() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.reminders.replan()

        nowMs = at(10, 1)
        try stores.reminders.respond(.tapped, habitId: id, ringDay: today, step: 0)
        XCTAssertEqual(try events(stores, id).map(\.kind), [.shown, .tapped])
        XCTAssertTrue(center.removedDelivered.contains(ringId(id, 0)), "an answered ring asks nothing more")
    }

    func testARingAnsweredOnAnotherDeviceIsTakenOut() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.reminders.replan()
        nowMs = at(10, 5)
        try stores.reminders.replan()
        XCTAssertFalse(center.removedDelivered.contains(ringId(id, 0)))

        try stores.record.database.write { db in
            try Nudges.insert(db, NudgeEventRow(
                id: stores.record.writer.newId(), habitId: id, day: today, step: 0, kind: .skipped,
                deviceId: Uuid7.shared.at(ms: 1), titleKey: nil, bodyKey: nil, occurredAt: nowMs
            ))
        }
        try stores.reminders.replan()
        XCTAssertTrue(center.removedDelivered.contains(ringId(id, 0)))
        XCTAssertTrue(rings(id, on: today).isEmpty)
    }

    func testAnotherDevicesRefusalLeavesThisOnesRemindersRinging() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.reminders.replan()
        nowMs = at(10, 5)
        try stores.reminders.replan()
        let planned = rings(id, on: today)
        XCTAssertFalse(planned.isEmpty)

        // The ring this device showed, and one past it, refused elsewhere.
        try stores.record.database.write { db in
            try Nudges.insert(db, NudgeRow(habitId: id, day: today, step: 1, dueAt: nowMs))
            for step in [Int32(0), 1] {
                try Nudges.insert(db, NudgeEventRow(
                    id: stores.record.writer.newId(), habitId: id, day: today, step: step, kind: .refused,
                    deviceId: Uuid7.shared.at(ms: 1), titleKey: nil, bodyKey: nil, occurredAt: nowMs
                ))
            }
        }
        try stores.reminders.replan()
        XCTAssertFalse(center.removedDelivered.contains(ringId(id, 0)))
        XCTAssertEqual(rings(id, on: today).count, planned.count)
    }

    func testAnArchivedHabitsAnswerRecordsNothing() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        try stores.reminders.replan()
        XCTAssertEqual(try stores.habits.archive(id), .archived)

        nowMs = at(10, 1)
        try stores.reminders.respond(.skipped, habitId: id, ringDay: today, step: 0)
        XCTAssertFalse(try events(stores, id).contains { $0.kind == .skipped })
    }

    // MARK: - Saved past its minute

    func testAHabitSavedPastItsMinutePlansFromTomorrowAndLeavesTheTray() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        assertSaved(try stores.habits.rename(id, to: "Gym"))
        try stores.reminders.replan()

        nowMs = at(10, 5)
        assertSaved(try stores.habits.edit(id, HabitDraft(name: "Gym", minute: 9 * 60)))
        try stores.reminders.replan()

        XCTAssertEqual(try fireTimes(id, on: today), [])
        XCTAssertEqual(try fireTimes(id, on: "2026-06-16").first, at(9, days: 1))
        XCTAssertEqual(try shownAt(stores, id), [at(10)], "the ring that came is still recorded")
        XCTAssertTrue(center.removedDelivered.contains(ringId(id, 0)))
    }

    func testAMinuteCorrectedToOneAheadRingsToday() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        nowMs = at(15)
        assertSaved(try stores.habits.edit(id, HabitDraft(name: "Gym", minute: 9 * 60)))
        assertSaved(try stores.habits.edit(id, HabitDraft(name: "Gym", minute: 21 * 60)))
        try stores.reminders.replan()
        XCTAssertEqual(try fireTimes(id, on: today).first, at(21))
    }

    /// The editor saves its unchanged fields with the switch, which must not count as a save.
    func testTurningOnlyTheSwitchOnPastTheMinuteStillRingsToday() throws {
        let stores = try makeStores()
        let id = try seedId(stores)
        assertSaved(try stores.habits.rename(id, to: "Gym"))
        stores.record.settings.setRemindersOn(false, for: id)

        nowMs = at(15)
        let gym = try XCTUnwrap(stores.habits.active.first)
        assertSaved(try stores.habits.edit(id, gym.draft))
        stores.record.settings.setRemindersOn(true, for: id)
        try stores.reminders.replan()
        XCTAssertEqual(try fireTimes(id, on: today).first, at(15, 10))
    }
}
