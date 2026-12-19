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
        /// Refused by sync: a session is open on another device.
        case openElsewhere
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

    /// The gated check-in: sync is asked for the session's uuid first, unless a session is already
    /// open here (then refused below without asking), and told of the write after.
    func checkIn(asking sync: SessionSync) async throws -> CheckInOutcome {
        if try openRow() != nil { return try checkIn() }
        guard let uuid = await sync.beforeCheckIn() else { return .openElsewhere }
        let outcome = try checkIn(uuid: uuid)
        sync.afterCheckIn(uuid: uuid, opened: outcome == .opened)
        return outcome
    }

    /// The gated check-out: sync says when the session may close, or that it may not (nil returned,
    /// nothing written).
    func checkOut(closedBy: ClosedBy, asking sync: SessionSync) async throws -> SessionRow? {
        guard let open = try openRow() else { return nil }
        let closed: SessionRow?
        // Both writes close `open` itself: a round while sync is asked may have closed it and adopted
        // another device's session, which this check-out must not touch.
        switch await sync.beforeCheckOut(open, closedBy: closedBy) {
        case .now: closed = try checkOut(open, at: Clock.nowMs(now()), closedBy: closedBy)
        case let .at(instant): closed = try closeSynced(uuid: open.uuid, at: instant, closedBy: closedBy)
        case .refused: return nil
        }
        if let closed { sync.afterCheckOut(closed) }
        return closed
    }

    func checkIn(uuid: String = UUID().uuidString.lowercased()) throws -> CheckInOutcome {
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
                    uuid: uuid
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

    /// Closes the open session at `at` (now when nil), recording what ended it (`ClosedBy`, a CSV
    /// column). Returns the closed row, or nil when nothing was open.
    @discardableResult
    func checkOut(closedBy: ClosedBy = .inApp, at: Int64? = nil) throws -> SessionRow? {
        guard let open = try openRow() else { return nil }
        return try checkOut(open, at: at ?? Clock.nowMs(now()), closedBy: closedBy)
    }

    /// Closes `open` at `stopMs`; nil when it closed since.
    private func checkOut(_ open: SessionRow, at stopMs: Int64, closedBy: ClosedBy) throws -> SessionRow? {
        let closed = try close(open, at: stopMs, closedBy: closedBy)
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

    /// Every session of every habit, for sync to read the record.
    func allSessions() throws -> [SessionRow] {
        try database.read { db in try SessionRow.fetchAll(db, sql: "SELECT * FROM sessions") }
    }

    /// Writes another device's session, as sync merged it in: refused when its uuid is already here,
    /// or when it is open while a session is open here (the merge closes one first). An open one is
    /// recorded in `zone`, its check-in zone, so its midnight is the same on every device.
    @discardableResult
    func adoptSynced(_ session: SessionRow, zone: TimeZone) throws -> SessionRow? {
        let adopted: SessionRow? = try database.write { db in
            let held = try Bool.fetchOne(db, sql: "SELECT EXISTS(SELECT 1 FROM sessions WHERE uuid = ?)", arguments: [session.uuid]) ?? false
            if held { return nil }
            if session.stoppedAt == nil,
               try SessionRow.fetchOne(db, sql: "SELECT * FROM sessions WHERE stopped_at IS NULL LIMIT 1") != nil {
                return nil
            }
            var row = session
            row.id = nil
            try row.insert(db)
            return row
        }
        if let adopted, adopted.stoppedAt == nil, let id = adopted.id { zones.record(sessionId: id, zone: zone) }
        if adopted != nil { try reload() }
        return adopted
    }

    /// Closes the open session `uuid` at `stopMs`: as another device closed it, or as a check-out the
    /// sync server already holds. Nil when it is absent or already closed.
    @discardableResult
    func closeSynced(uuid: String, at stopMs: Int64, closedBy: ClosedBy) throws -> SessionRow? {
        guard let open = try database.read({ db in
            try SessionRow.fetchOne(db, sql: "SELECT * FROM sessions WHERE uuid = ? AND stopped_at IS NULL", arguments: [uuid])
        }) else { return nil }
        let closed = try close(open, at: stopMs, closedBy: closedBy)
        if closed != nil { try reload() }
        return closed
    }

    /// Moves a closed session's close to the one every device keeps (`SyncMerge`): the one write
    /// to a closed row.
    @discardableResult
    func restampClose(uuid: String, at stopMs: Int64, closedBy: ClosedBy) throws -> Bool {
        let changed = try database.write { db in
            guard let row = try SessionRow.fetchOne(
                db, sql: "SELECT * FROM sessions WHERE uuid = ? AND stopped_at IS NOT NULL", arguments: [uuid]
            ) else { return 0 }
            try db.execute(
                sql: "UPDATE sessions SET stopped_at = ?, duration = ?, closed_by = ? WHERE id = ?",
                arguments: [
                    stopMs, SessionRules.shared.durationMs(startedAtMs: row.startedAt, stoppedAtMs: stopMs),
                    closedBy.storedValue, row.id,
                ]
            )
            return db.changesCount
        }
        if changed > 0 { try reload() }
        return changed > 0
    }

    private func openRow() throws -> SessionRow? {
        try database.read { db in
            try SessionRow.fetchOne(db, sql: "SELECT * FROM sessions WHERE stopped_at IS NULL LIMIT 1")
        }
    }

    private func closeForgottenSession() throws {
        guard let open = try openRow() else { return }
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
