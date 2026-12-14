import Foundation
import GRDB
import Observation
import Shared

/// The open session (across all habits), the shown habit's sessions today, and the only two writes,
/// check-in and check-out, plus the day-boundary close of a forgotten session. Every rule a write follows comes
/// from the shared `SessionRules`, so a session ends, lasts and is refused exactly as on Android.
/// Each write is one GRDB transaction, which serializes it against every other write.
@MainActor
@Observable
final class SessionStore {

    enum CheckInOutcome: Equatable {
        case opened
        case alreadyOpen
        case otherHabitOpen
    }

    private(set) var openSession: SessionRow?
    private(set) var todaySessions: [SessionRow] = []
    /// Whether the shown habit holds any session, open ones included: Check-In shows its first-run
    /// empty state until it does, rather than a gauge that would only ever read zero.
    private(set) var hasEverTracked = false
    /// Whether the last read of the record failed, so the screen says so rather than showing what
    /// the read before it left.
    private(set) var readFailed = false

    private let database: DatabaseQueue
    private let zones: SessionZones
    private let now: () -> Date
    private let zone: () -> TimeZone
    /// The open session's reminders, re-synced on every read of the record, so whichever write
    /// opened or closed the session (a check-in, a check-out, the midnight close) also arms or clears
    /// them, as Android's `SessionActions` does.
    private let reminders: SessionReminders?
    /// The open session's Live Activity, re-synced with its reminders.
    private let activity: SessionActivity?
    /// The habit check-in writes to and today's list reads, set through `show(habitId:)`.
    private(set) var habitId: Int64

    init(
        database: DatabaseQueue,
        zones: SessionZones = SessionZones(),
        now: @escaping () -> Date = Date.init,
        zone: @escaping () -> TimeZone = { TimeZone.current },
        reminders: SessionReminders? = nil,
        activity: SessionActivity? = nil,
        habitId: Int64 = RecordDatabase.seedHabitId
    ) {
        self.reminders = reminders
        self.activity = activity
        self.habitId = habitId
        self.database = database
        self.zones = zones
        self.now = now
        self.zone = zone
    }

    /// Closes a forgotten session, then reads the record. Run before anything is drawn and on every
    /// return to the foreground, so no past day's session is ever shown as running (iOS rule 2).
    func refresh() throws {
        try closeForgottenSession()
        try reload()
    }

    /// `habitId`'s completed sessions on `dateKey`: how many, and their summed duration.
    func daySummary(habitId: Int64, dateKey: String) throws -> (count: Int, totalMs: Int64) {
        try database.read { db in
            let row = try Row.fetchOne(
                db,
                sql: """
                    SELECT COUNT(*) AS count, COALESCE(SUM(duration), 0) AS total FROM sessions
                    WHERE habit_id = ? AND date_key = ? AND stopped_at IS NOT NULL
                    """,
                arguments: [habitId, dateKey]
            )
            return (row?["count"] ?? 0, row?["total"] ?? 0)
        }
    }

    /// Whether the user has ever checked out, of any habit: a closed session neither the day boundary
    /// nor a handover closed. Unscoped and never displayed: it times the one-time widget page. The
    /// literals are `ClosedBy.DAY_BOUNDARY`'s and `ClosedBy.HANDOVER`'s frozen stored values, and
    /// `IS NOT` counts a row whose value is null.
    func hasUserCheckOut() throws -> Bool {
        try database.read { db in
            try Bool.fetchOne(
                db,
                sql: """
                    SELECT EXISTS(SELECT 1 FROM sessions WHERE stopped_at IS NOT NULL
                    AND closed_by IS NOT 'day_boundary' AND closed_by IS NOT 'handover')
                    """
            ) ?? false
        }
    }

    /// Shows `habitId`: the habit the next check-in writes to and today's list reads.
    func show(habitId: Int64) throws {
        guard habitId != self.habitId || readFailed else { return }
        self.habitId = habitId
        try reload()
    }

    func checkIn() throws -> CheckInOutcome {
        let nowDate = now()
        let currentZone = zone()
        let (outcome, opened, name): (CheckInOutcome, SessionRow?, String?) = try database.write { db in
            let open = try SessionRow.fetchOne(db, sql: "SELECT * FROM sessions WHERE stopped_at IS NULL LIMIT 1")
            let conflict = SessionRules.shared.conflictFor(
                openHabitId: open.map { KotlinLong(value: $0.habitId) },
                habitId: habitId
            )
            switch conflict {
            case .sameHabit: return (.alreadyOpen, nil, nil)
            case .otherHabit: return (.otherHabitOpen, nil, nil)
            default:
                var row = SessionRow(
                    id: nil,
                    startedAt: Clock.nowMs(nowDate),
                    stoppedAt: nil,
                    duration: nil,
                    dateKey: Clock.dateKey(nowDate, in: currentZone),
                    closedBy: nil,
                    habitId: habitId,
                    uuid: UUID().uuidString.lowercased()
                )
                try row.insert(db)
                if let id = row.id { zones.record(sessionId: id, zone: currentZone) }
                let name = try? String.fetchOne(db, sql: "SELECT name FROM habits WHERE id = ?", arguments: [habitId])
                return (.opened, row, name)
            }
        }
        do {
            try reload()
        } catch {
            if let opened { follow(open: opened, name: name) }
        }
        return outcome
    }

    /// Closes the open session at now, recording what ended it (`ClosedBy`, a CSV column). Returns
    /// the closed row, or nil when nothing was open.
    @discardableResult
    func checkOut(closedBy: ClosedBy = .inApp) throws -> SessionRow? {
        guard let open = try database.read({ db in
            try SessionRow.fetchOne(db, sql: "SELECT * FROM sessions WHERE stopped_at IS NULL LIMIT 1")
        }) else { return nil }
        let closed = try close(open, at: Clock.nowMs(now()), closedBy: closedBy)
        do {
            try reload()
        } catch {
            if closed != nil { follow(open: nil, name: nil) }
        }
        return closed
    }

    /// The instant the open session's day ends, read in the zone it was checked in under.
    func dayBoundary(of session: SessionRow) -> Int64 {
        let checkInZone = session.id.flatMap(zones.zone(of:)) ?? zone()
        return SessionRules.shared.dayBoundaryFor(
            dateKey: session.dateKey,
            startedAtMs: session.startedAt,
            zone: Clock.kotlinZone(checkInZone)
        )
    }

    private func closeForgottenSession() throws {
        guard let open = try database.read({ db in
            try SessionRow.fetchOne(db, sql: "SELECT * FROM sessions WHERE stopped_at IS NULL LIMIT 1")
        }) else { return }
        let nowMs = Clock.nowMs(now())
        let boundary = dayBoundary(of: open)
        guard nowMs >= boundary else { return }
        let stamp = SessionRules.shared.dayBoundaryStamp(
            boundaryAtMs: boundary, startedAtMs: open.startedAt, nowMs: nowMs
        )
        try close(open, at: stamp, closedBy: ClosedBy.dayBoundary)
    }

    /// Closes `session` once: the `UPDATE` carries `stopped_at IS NULL`, so a second closer racing
    /// this one changes nothing and gets nil, as `CheckInSessionDao.closeIfOpen` does on Android.
    @discardableResult
    private func close(_ session: SessionRow, at stopMs: Int64, closedBy: ClosedBy) throws -> SessionRow? {
        guard let id = session.id else { return nil }
        let duration = SessionRules.shared.durationMs(startedAtMs: session.startedAt, stoppedAtMs: stopMs)
        let changed = try database.write { db in
            try db.execute(
                sql: """
                    UPDATE sessions SET stopped_at = ?, duration = ?, closed_by = ?
                    WHERE id = ? AND stopped_at IS NULL
                    """,
                arguments: [stopMs, duration, closedBy.storedValue, id]
            )
            return db.changesCount
        }
        guard changed > 0 else { return nil }
        zones.clear()
        var closed = session
        closed.stoppedAt = stopMs
        closed.duration = duration
        closed.closedBy = closedBy.storedValue
        return closed
    }

    private func reload() throws {
        do {
            try read()
        } catch {
            if !readFailed { readFailed = true }
            throw error
        }
        if readFailed { readFailed = false }
    }

    private func read() throws {
        let todayKey = Clock.dateKey(now(), in: zone())
        let (open, openName, today, tracked) = try database.read { db in
            let open = try SessionRow.fetchOne(db, sql: "SELECT * FROM sessions WHERE stopped_at IS NULL LIMIT 1")
            return (
                open,
                try open.flatMap {
                    try String.fetchOne(db, sql: "SELECT name FROM habits WHERE id = ?", arguments: [$0.habitId])
                },
                try SessionRow.fetchAll(
                    db,
                    sql: "SELECT * FROM sessions WHERE habit_id = ? AND date_key = ? ORDER BY started_at ASC",
                    arguments: [habitId, todayKey]
                ),
                try Bool.fetchOne(
                    db, sql: "SELECT EXISTS(SELECT 1 FROM sessions WHERE habit_id = ?)", arguments: [habitId]
                ) ?? false
            )
        }
        openSession = open
        todaySessions = today
        hasEverTracked = tracked
        follow(open: open, name: openName)
    }

    /// Brings the widget's boundary, the session reminders and the Live Activity in line with the
    /// open session. A write whose re-read failed calls it with the row it wrote, so its outcome
    /// still reaches all three.
    private func follow(open: SessionRow?, name: String?) {
        let boundary = open.map(dayBoundary(of:))
        if let id = open?.id, let boundary {
            OpenSessionBoundary.record(sessionId: id, atMs: boundary)
        } else {
            OpenSessionBoundary.clear()
        }
        reminders?.sync(open: open, dayBoundaryMs: boundary, nowMs: Clock.nowMs(now()))
        activity?.sync(open: open, habitName: name, dayBoundaryMs: boundary)
    }
}
