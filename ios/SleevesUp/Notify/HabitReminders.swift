import Foundation
import GRDB
import Shared
import UserNotifications

/// Each active habit's ladder of reminders (iOS rules 3 and 7), planned ahead by the shared
/// `NudgePlan.planLadders` from the same `NudgeFacts` Android rings from, and redone whenever app code
/// runs: on open, on return to the foreground, at midnight, after every check-in and check-out, after
/// any change to the habits or their reminders, after a sync round applied something, on a background
/// refresh and on every answer (`respond`). A Clear runs no code: the plan already treats every ring
/// as left alone.
///
/// A replan settles the rings whose instant has passed into the record as shown, then replaces every
/// pending ring with the new plan. Each ring is its own request (`identifier`), named by the record's
/// key for it, since a delivered one cannot be replaced in place; a habit's rings share one thread in
/// Notification Center, and every replan takes out all but the newest one still ringing, and every
/// ring answered on any device, or of a habit checked in to, skipped, saved past its minute, switched
/// off or archived since.
///
/// Done comes from the record (a session dated today), as on Android, and so does the Hold: another
/// habit's session open and dated today plans no re-rings, and the ladder resumes one snooze length
/// after the last check-out of the day.
@MainActor
final class HabitReminders {

    /// How far back delivered rings are looked for to take out of Notification Center: fifteen days,
    /// longer than a ring plausibly sits unread there.
    static let cleanupReachMs: Int64 = 15 * 24 * TimeUnitsKt.MILLIS_PER_HOUR

    private let writer: RecordWriter
    private let settings: SettingsStore
    private let plan: ReminderPlan
    private let center: NotificationScheduling
    private let now: () -> Date
    private let zone: () -> TimeZone

    init(
        stores: RecordStores,
        plan: ReminderPlan,
        center: NotificationScheduling = UNUserNotificationCenter.current(),
        now: @escaping () -> Date = Date.init,
        zone: @escaping () -> TimeZone = { TimeZone.current }
    ) {
        writer = stores.writer
        settings = stores.settings
        self.plan = plan
        self.center = center
        self.now = now
        self.zone = zone
    }

    /// The identifier a ring is scheduled under: the record's key for it.
    static func identifier(habitId: String, day: String, step: Int) -> String { "nudge-\(habitId)-\(day)-\(step)" }

    /// The Notification Center thread a habit's rings are grouped under.
    static func threadIdentifier(habitId: String) -> String { "habit-\(habitId)" }

    /// Records `kind` (`snoozed`, `skipped` or `tapped`) for `habitId`'s ring `step` of `ringDay`, then
    /// replans. The ring is settled first, in the same transaction, since an answer can come before any
    /// replan has. An answer to an earlier day's ring (given after midnight) or about a habit no longer
    /// active records nothing. A ring dated after today (one planned just past midnight, then a westward
    /// zone change) is answered as today's latest, as on Android. Returns the new plan's cut.
    @discardableResult
    func respond(_ kind: NudgeEventKind, habitId: String, ringDay: String, step: Int) throws -> Int64? {
        let nowMs = Clock.nowMs(now())
        let today = Clock.dateKey(now(), in: zone())
        let isAnswered = { (ring: ReminderPlan.Ring) in
            ring.habitId == habitId && ring.day == ringDay && ring.step == step
        }
        try settle(where: { $0.fireAt <= nowMs || isAnswered($0) }, then: { db, changes in
            // ISO dates order as strings.
            guard ringDay >= today, let habit = try Habits.byId(db, habitId), !habit.archived else { return }
            let rung = try Nudges.of(db, habitId: habitId, day: today)
            guard let answered = ringDay == today
                ? rung.first(where: { $0.step == step }) : rung.max(by: { $0.step < $1.step })
            else { return }
            let event = NudgeEventRow(
                id: self.writer.newId(), habitId: habitId, day: today, step: answered.step, kind: kind,
                deviceId: self.writer.deviceId, titleKey: nil, bodyKey: nil, occurredAt: nowMs
            )
            try Nudges.insert(db, event)
            changes.add(.of(nudges: [], events: [event]))
        })
        return try replan()
    }

    /// Replaces the plan, takes stale rings out of Notification Center and stores the plan's cut.
    /// Returns the cut: the earliest ring the plan should hold but left out, or nil.
    @discardableResult
    func replan() throws -> Int64? {
        let nowMs = Clock.nowMs(now())
        let currentZone = zone()
        let today = Clock.localDate(now(), in: currentZone)
        try settle(where: { $0.fireAt <= nowMs })
        let previous = try plan.rings()
        let cutoff = NudgeRecord.shared.retentionCutoff(nowMs: nowMs)
        try writer.database.write { db in try Nudges.prune(db, beforeMs: cutoff) }

        let reminded = try readDay(today: today, nowMs: nowMs).filter { settings.remindersOn($0.habit.id) }
        let next = NudgePlan.shared.planLadders(
            habits: reminded.map(\.ladder), nowMs: nowMs, zone: Clock.kotlinZone(currentZone),
            copy: { NudgeCatalog.keys($0) }
        )

        center.removeDelivered(try staleDelivered(nowMs: nowMs, ringing: reminded.compactMap(\.ringing)))
        center.removePending(previous.map { Self.identifier(habitId: $0.habitId, day: $0.day, step: $0.step) })
        let names = Dictionary(uniqueKeysWithValues: reminded.map { ($0.habit.id, $0.habit.name) })
        var scheduled: [ReminderPlan.Ring] = []
        for entry in next.rings {
            guard let title = NudgeCatalog.title(entry.titleKey, habitName: names[entry.habitId] ?? nil),
                  let body = NudgeCatalog.body(entry.bodyKey)
            else { continue }
            let ring = ReminderPlan.Ring(
                habitId: entry.habitId, day: entry.date.description(), step: Int(entry.step), fireAt: entry.fireAtMs,
                titleKey: entry.titleKey, bodyKey: entry.bodyKey
            )
            schedule(ring, title: title, body: body, nowMs: nowMs)
            scheduled.append(ring)
        }
        let cut = next.truncatedAtMs?.int64Value
        try plan.replace(with: scheduled, cutMs: cut)
        return cut
    }

    private func schedule(_ ring: ReminderPlan.Ring, title: String, body: String, nowMs: Int64) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        content.categoryIdentifier = NotificationKinds.habitReminder
        content.threadIdentifier = Self.threadIdentifier(habitId: ring.habitId)
        content.userInfo = [
            NotificationKinds.habitIdKey: ring.habitId,
            NotificationKinds.dateKeyKey: ring.day,
            NotificationKinds.stepKey: ring.step,
        ]
        // No ring near now is skipped: its pending request was just removed, so skipping it could
        // lose it. A replan racing the instant can show one twice, which is the lesser fault.
        let interval = TimeInterval(ring.fireAt - nowMs) / 1000
        center.add(UNNotificationRequest(
            identifier: Self.identifier(habitId: ring.habitId, day: ring.day, step: ring.step),
            content: content,
            trigger: UNTimeIntervalNotificationTrigger(timeInterval: max(interval, 1), repeats: false)
        ))
    }

    /// Records the planned rings that `isDue` picks as shown, each its `nudges` row (kept as it is when
    /// another device wrote that ring first) and this device's `shown` event with its wording, then
    /// runs `answer` in the same transaction. A ring is dropped from the plan only once recorded, so a
    /// crash between the two records it again as nothing new.
    private func settle(
        where isDue: (ReminderPlan.Ring) -> Bool,
        then answer: (Database, RecordWriter.Changes) throws -> Void = { _, _ in }
    ) throws {
        let due = try plan.rings().filter(isDue)
        try writer.write { db, changes in
            for ring in due where try Habits.byId(db, ring.habitId) != nil {
                let known = try Nudges.events(db, habitId: ring.habitId, day: ring.day).contains {
                    $0.step == ring.step && $0.deviceId == self.writer.deviceId && $0.kind == .shown
                }
                if known { continue }
                let nudge = NudgeRow(
                    habitId: ring.habitId, day: ring.day, step: Int32(ring.step), dueAt: ring.fireAt
                )
                let event = NudgeEventRow(
                    id: self.writer.newId(), habitId: ring.habitId, day: ring.day, step: Int32(ring.step), kind: .shown,
                    deviceId: self.writer.deviceId, titleKey: ring.titleKey, bodyKey: ring.bodyKey,
                    occurredAt: ring.fireAt
                )
                let isNew = try Nudges.insert(db, nudge)
                try Nudges.insert(db, event)
                changes.add(.of(nudges: isNew ? [nudge] : [], events: [event]))
            }
            try answer(db, changes)
        }
        center.removePending(due.map { Self.identifier(habitId: $0.habitId, day: $0.day, step: $0.step) })
        try plan.settled(due)
    }

    /// The identifiers of every ring within `cleanupReachMs` but those in `ringing`: each habit's
    /// newest ring today, while nothing has answered it.
    private func staleDelivered(nowMs: Int64, ringing: [NudgeKey]) throws -> [String] {
        let keep = Set(ringing.map { Self.identifier(habitId: $0.habitId, day: $0.day, step: Int($0.step)) })
        return try writer.database.read { db in try Nudges.due(db, sinceMs: nowMs - Self.cleanupReachMs) }
            .map { Self.identifier(habitId: $0.habitId, day: $0.day, step: Int($0.step)) }
            .filter { !keep.contains($0) }
    }

    /// One active habit as the plan reads it from the record.
    private struct HabitDay {
        let habit: StoredHabit
        let ladder: LadderHabit
        /// Today's newest ring, while it still asks: the one reminder of this habit left in
        /// Notification Center.
        let ringing: NudgeKey?
    }

    /// The active habits' days, in the order every device shares, from one read of the record.
    private func readDay(today: Kotlinx_datetimeLocalDate, nowMs: Int64) throws -> [HabitDay] {
        let key = today.description()
        return try writer.database.read { db in
            let sessions = try Sessions.onDays(db, habitId: nil, from: today, through: today)
            let open = sessions.first { $0.stoppedAt == nil }
            let lastCheckOut = sessions.compactMap(\.stoppedAt).max()
            return try Habits.active(db).map { habit in
                let events = NudgeRecord.shared.heardOn(
                    deviceId: writer.deviceId, events: try Nudges.events(db, habitId: habit.id, day: key)
                )
                let facts = NudgeRecord.shared.facts(
                    nowMs: nowMs,
                    reminderMinute: Int32(habit.reminderMinute),
                    snoozeMinutes: Int32(habit.snoozeMinutes),
                    habitSavedAtMs: habit.shared.updatedAt,
                    todaysEvents: events,
                    hasCheckedInToday: sessions.contains { $0.habitId == habit.id },
                    heldByOtherSession: open.map { $0.habitId != habit.id } ?? false,
                    lastCheckOutTodayMs: lastCheckOut.map { KotlinLong(value: $0) }
                )
                let newest = events.max { $0.step < $1.step }
                let savedLate = NudgeSchedule.shared.savedAfterOpening(
                    savedAtMs: habit.shared.updatedAt, nowMs: nowMs, zone: Clock.kotlinZone(zone()),
                    reminderMinute: Int32(habit.reminderMinute)
                )
                let answered = events.contains { $0.step == newest?.step && $0.kind != .shown }
                return HabitDay(
                    habit: habit,
                    ladder: LadderHabit(
                        habitId: habit.id,
                        today: facts,
                        lastSessionDayBeforeToday: try Sessions.lastDay(db, habitId: habit.id, before: today)
                            .flatMap(Clock.localDate(key:)),
                        nextStepToday: NudgeRecord.shared.nextStep(todaysEvents: events),
                        todaysWording: NudgeRecord.shared.todaysWording(todaysEvents: events),
                        shownWording: NudgeRecord.shared.wordingHistory(shownEvents: try Nudges.shown(
                            db, habitId: habit.id, sinceMs: nowMs - NudgeVoice.shared.HISTORY_MS
                        ))
                    ),
                    ringing: facts.hasCheckedInToday || facts.skippedToday || savedLate || answered
                        ? nil : newest?.nudgeKey
                )
            }
        }
    }
}
