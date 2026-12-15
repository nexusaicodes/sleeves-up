import Foundation
import GRDB
import Shared
import UserNotifications

/// Each active habit's ladder of reminders (iOS rules 3 and 7), planned ahead by the shared
/// `NudgePlan.planLadders` from the same `NudgeFacts` Android rings from, and redone whenever app code
/// runs: on open, on return to the foreground, at midnight, after every check-in and check-out, after
/// any change to the habits or their reminder settings, on a background refresh and on every Snooze
/// or Skip today (`respond`). A Clear runs no code: the plan already treats every ring as left alone.
///
/// A replan settles the rings whose instant has passed into the ledger as shown, then replaces every
/// pending ring with the new plan. Each ring is its own request (`identifier(habitUuid:fireAtMs:)`),
/// since pending requests are unique by identifier and a delivered one cannot be replaced in place;
/// a habit's rings share one thread in Notification Center, and every replan takes out all but the
/// newest still-ringing one, and every ring of a habit checked in to, skipped, switched off or
/// archived since, as Android's `PostedNudges.retire` does.
///
/// Done comes from the record (a session dated today), as on Android, and so does the Hold: another
/// habit's session open and dated today plans no re-rings, and the ladder resumes one snooze length
/// after the last check-out of the day.
@MainActor
final class HabitReminders {

    /// How far back delivered rings are looked for to take out of Notification Center: fifteen days,
    /// longer than a ring plausibly sits unread there, and a small slice of the `NudgeVoice.HISTORY_MS`
    /// of rings the ledger keeps for the wording rotation, so each replan reads few rows.
    static let cleanupReachMs: Int64 = 15 * 24 * TimeUnitsKt.MILLIS_PER_HOUR

    private let record: DatabaseQueue
    private let ledger: NudgeLedger
    private let settings: ReminderSettings
    private let center: NotificationScheduling
    private let now: () -> Date
    private let zone: () -> TimeZone

    init(
        record: DatabaseQueue,
        ledger: NudgeLedger,
        settings: ReminderSettings,
        center: NotificationScheduling = UNUserNotificationCenter.current(),
        now: @escaping () -> Date = Date.init,
        zone: @escaping () -> TimeZone = { TimeZone.current }
    ) {
        self.record = record
        self.ledger = ledger
        self.settings = settings
        self.center = center
        self.now = now
        self.zone = zone
    }

    /// The identifier a habit's ring at `fireAtMs` is scheduled under, one per ring.
    static func identifier(habitUuid: String, fireAtMs: Int64) -> String {
        "nudge-\(habitUuid)-\(fireAtMs)"
    }

    /// The identifier a once-a-day reminder for `dateKey` was scheduled under before the ladder,
    /// still possibly in Notification Center.
    static func dayIdentifier(habitUuid: String, dateKey: String) -> String {
        "nudge-\(habitUuid)-\(dateKey)"
    }

    /// The Notification Center thread a habit's rings are grouped under.
    static func threadIdentifier(habitUuid: String) -> String {
        "habit-\(habitUuid)"
    }

    /// Records `response` to a ring of `habitUuid` for `ringDateKey`, then replans. An answer to an
    /// earlier day's ring (given after midnight) or about a habit no longer active records nothing. A
    /// ring dated after today (one planned just past midnight, then a westward zone change) is
    /// answered as today's, since today's ladder already counts it by its instant, as on Android.
    /// Returns the new plan's cut.
    @discardableResult
    func respond(_ response: NudgeResponse, habitUuid: String, ringDateKey: String) throws -> Int64? {
        let nowDate = now()
        let active = try record.read { db in
            try Bool.fetchOne(
                db, sql: "SELECT EXISTS (SELECT 1 FROM habits WHERE uuid = ? AND archived = 0)", arguments: [habitUuid]
            ) ?? false
        }
        // ISO dates order as strings.
        if active, ringDateKey >= Clock.dateKey(nowDate, in: zone()) {
            try ledger.recordResponse(habitUuid: habitUuid, at: Clock.nowMs(nowDate), response: response)
        }
        return try replan()
    }

    /// Replaces the plan, takes stale rings out of Notification Center and stores the plan's cut.
    /// Returns the cut: the earliest ring the plan should hold but left out, or nil.
    @discardableResult
    func replan() throws -> Int64? {
        let nowDate = now()
        let nowMs = Clock.nowMs(nowDate)
        let currentZone = zone()
        let todayKey = Clock.dateKey(nowDate, in: currentZone)
        let startOfToday = Clock.startOfDayMs(nowDate, in: currentZone)
        // Everything the last plan scheduled is replaced, the rings settled as shown included.
        let previous = try ledger.plannedIdentifiers()
        try ledger.settle(
            nowMs: nowMs,
            keepSince: nowMs - NudgeVoice.shared.HISTORY_MS,
            keepResponsesSince: Self.startOfYesterday(nowDate, in: currentZone)
        )

        let day = try readDay(todayKey: todayKey)
        // Creation time, then uuid: an order every synced device shares, so each moves the same habit.
        let inSharedOrder = day.habits.map(\.row).sorted { ($0.createdAt, $0.uuid) < ($1.createdAt, $1.uuid) }
        settings.resolveClashes(activeInCreationOrder: inSharedOrder.map(\.uuid))

        let reminded = day.habits.filter { settings.isOn($0.row.uuid) }
        var ringing = Set<String>()
        let ladders = try reminded.map { habit -> LadderHabit in
            let uuid = habit.row.uuid
            let rings = try ledger.rings(habitUuid: uuid, sinceMs: startOfToday)
            let skipped = try ledger.lastResponse(habitUuid: uuid, response: .skip, sinceMs: startOfToday) != nil
            let held = day.open.map { $0.dateKey == todayKey && $0.habitId != habit.row.id } ?? false
            let facts = NudgeFacts(
                nowMillis: nowMs,
                reminderMinute: Int32(settings.minute(uuid)),
                snoozeMinutes: Int32(settings.snoozeMinutes(uuid)),
                hasCheckedInToday: habit.sessionToday,
                skippedToday: skipped,
                refusedToday: false,
                ringsTodayMs: rings.map { KotlinLong(value: $0.at) },
                lastSnoozeAtMs: try ledger.lastResponse(habitUuid: uuid, response: .snooze, sinceMs: startOfToday)
                    .map { KotlinLong(value: $0) },
                heldByOtherSession: held,
                lastCheckOutTodayMs: day.lastCheckOut.map { KotlinLong(value: $0) }
            )
            if !habit.sessionToday, !skipped { ringing.insert(uuid) }
            return LadderHabit(
                habitId: habit.row.id,
                uuid: uuid,
                today: facts,
                lastSessionDayBeforeToday: habit.lastSessionKey.flatMap(Clock.localDate(key:)),
                todaysWording: rings.first.map { RingWording(titleKey: $0.titleKey, bodyKey: $0.bodyKey) },
                shownWording: try ledger.shownWording(
                    habitUuid: uuid, sinceMs: nowMs - NudgeVoice.shared.HISTORY_MS
                ).mapValues { KotlinLong(value: $0) }
            )
        }
        let plan = NudgePlan.shared.planLadders(
            habits: ladders,
            nowMs: nowMs,
            zone: Clock.kotlinZone(currentZone),
            copy: { NudgeCatalog.keys($0) }
        )

        center.removeDelivered(try staleDelivered(
            nowMs: nowMs, startOfToday: startOfToday, ringing: ringing, zone: currentZone
        ))
        center.removePending(previous)
        let byId = Dictionary(uniqueKeysWithValues: reminded.map { ($0.row.id, $0.row) })
        var scheduled: [NudgeLedger.Planned] = []
        for entry in plan.rings {
            guard let habit = byId[entry.habitId],
                  let title = NudgeCatalog.title(entry.titleKey, habitName: habit.name),
                  let body = NudgeCatalog.body(entry.bodyKey)
            else { continue }
            let identifier = Self.identifier(habitUuid: habit.uuid, fireAtMs: entry.fireAtMs)
            let content = UNMutableNotificationContent()
            content.title = title
            content.body = body
            content.sound = .default
            content.categoryIdentifier = NotificationKinds.habitReminder
            content.threadIdentifier = Self.threadIdentifier(habitUuid: habit.uuid)
            content.userInfo = [
                NotificationKinds.habitUuidKey: habit.uuid,
                NotificationKinds.dateKeyKey: entry.date.description(),
            ]
            // No ring near now is skipped: its pending request was just removed, so skipping it could
            // lose it. A replan racing the instant can show one twice, which is the lesser fault.
            let interval = TimeInterval(entry.fireAtMs - nowMs) / 1000
            center.add(UNNotificationRequest(
                identifier: identifier,
                content: content,
                trigger: UNTimeIntervalNotificationTrigger(timeInterval: max(interval, 1), repeats: false)
            ))
            scheduled.append(NudgeLedger.Planned(
                identifier: identifier, habitUuid: habit.uuid, fireAt: entry.fireAtMs,
                titleKey: entry.titleKey, bodyKey: entry.bodyKey
            ))
        }
        let cut = plan.truncatedAtMs?.int64Value
        try ledger.replacePlan(scheduled, cutMs: cut)
        return cut
    }

    /// The identifiers of every ring shown within `cleanupReachMs`, under both the ladder's and the
    /// once-a-day form, except the newest ring today of each habit in `ringing`, which stays as the
    /// one reminder of that habit in Notification Center.
    private func staleDelivered(
        nowMs: Int64, startOfToday: Int64, ringing: Set<String>, zone: TimeZone
    ) throws -> [String] {
        let shown = try ledger.shownRings(sinceMs: nowMs - Self.cleanupReachMs)
        var newestToday: [String: Int64] = [:]
        for ring in shown where ring.at >= startOfToday && ringing.contains(ring.habitUuid) {
            newestToday[ring.habitUuid] = max(newestToday[ring.habitUuid] ?? .min, ring.at)
        }
        return shown.flatMap { ring -> [String] in
            if newestToday[ring.habitUuid] == ring.at { return [] }
            return [
                Self.identifier(habitUuid: ring.habitUuid, fireAtMs: ring.at),
                Self.dayIdentifier(habitUuid: ring.habitUuid, dateKey: Clock.dateKey(Clock.date(ms: ring.at), in: zone)),
            ]
        }
    }

    /// One active habit as the plan reads it from the record.
    private struct HabitDay {
        let row: HabitRow
        /// A session of this habit is dated today, open or closed.
        let sessionToday: Bool
        let lastSessionKey: String?
    }

    /// The record's part of today: the active habits in creation order, the open session of any
    /// habit, and the latest check-out among today's sessions, from which a held ladder resumes.
    private struct RecordDay {
        let habits: [HabitDay]
        let open: (habitId: Int64, dateKey: String)?
        let lastCheckOut: Int64?
    }

    private func readDay(todayKey: String) throws -> RecordDay {
        try record.read { db in
            let habits = try HabitRow.fetchAll(db, sql: "SELECT * FROM habits WHERE archived = 0 ORDER BY id ASC").map { habit in
                HabitDay(
                    row: habit,
                    sessionToday: try Bool.fetchOne(
                        db, sql: "SELECT EXISTS (SELECT 1 FROM sessions WHERE habit_id = ? AND date_key = ?)",
                        arguments: [habit.id, todayKey]
                    ) ?? false,
                    lastSessionKey: try String.fetchOne(
                        db, sql: "SELECT MAX(date_key) FROM sessions WHERE habit_id = ? AND date_key < ?",
                        arguments: [habit.id, todayKey]
                    )
                )
            }
            let open = try Row.fetchOne(
                db, sql: "SELECT habit_id, date_key FROM sessions WHERE stopped_at IS NULL LIMIT 1"
            ).map { (habitId: $0["habit_id"] as Int64, dateKey: $0["date_key"] as String) }
            let lastCheckOut = try Int64.fetchOne(
                db, sql: "SELECT MAX(stopped_at) FROM sessions WHERE date_key = ?", arguments: [todayKey]
            )
            return RecordDay(habits: habits, open: open, lastCheckOut: lastCheckOut)
        }
    }

    /// The epoch millis of the midnight starting the day before `date`'s, in `zone`.
    private static func startOfYesterday(_ date: Date, in zone: TimeZone) -> Int64 {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        let today = calendar.startOfDay(for: date)
        return Clock.nowMs(calendar.date(byAdding: .day, value: -1, to: today) ?? today)
    }
}
