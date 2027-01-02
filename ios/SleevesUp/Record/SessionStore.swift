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

    private(set) var openSession: StoredSession?
    private(set) var todaySessions: [StoredSession] = []
    /// Whether the shown habit holds any session, open ones included: Check-In shows its first-run
    /// empty state until it does, rather than a gauge that would only ever read zero.
    private(set) var hasEverTracked = false
    /// Whether the last read of the record failed, so the screen says so rather than showing what
    /// the read before it left.
    private(set) var readFailed = false

    private let writer: RecordWriter
    private let now: () -> Date
    private let zone: () -> TimeZone
    /// The open session's reminders, re-synced on every read of the record, so whichever write
    /// opened or closed the session (a check-in, a check-out, the midnight close) also arms or clears
    /// them, as Android's `SessionActions` does.
    private let reminders: SessionReminders?
    /// The open session's Live Activity, re-synced with its reminders.
    private let activity: SessionActivity?
    /// The habit check-in writes to and today's list reads, set through `show(habitId:)`; nil until then.
    private(set) var habitId: String?

    init(
        stores: RecordStores,
        now: @escaping () -> Date = Date.init,
        zone: @escaping () -> TimeZone = { TimeZone.current },
        reminders: SessionReminders? = nil,
        activity: SessionActivity? = nil,
        habitId: String? = nil
    ) {
        writer = stores.writer
        self.reminders = reminders
        self.activity = activity
        self.habitId = habitId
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
    func daySummary(habitId: String, dateKey: String) throws -> (count: Int, totalMs: Int64) {
        guard let day = Clock.localDate(key: dateKey) else { return (0, 0) }
        let completed = try writer.database.read { db in
            try Sessions.onDays(db, habitId: habitId, from: day, through: day)
        }.compactMap(\.duration)
        return (completed.count, completed.reduce(0, +))
    }

    /// Whether the user has ever checked out, of any habit: a session closed by neither the day
    /// boundary nor a handover. Unscoped and never displayed: it times the one-time widget page.
    func hasUserCheckOut() throws -> Bool {
        try writer.database.read { db in
            try Bool.fetchOne(
                db, sql: "SELECT EXISTS(SELECT 1 FROM session_meta WHERE end_reason = ?)",
                arguments: [EndReason.checkedOut.key]
            ) ?? false
        }
    }

    /// Shows `habitId`: the habit the next check-in writes to and today's list reads.
    func show(habitId: String) throws {
        guard habitId != self.habitId || readFailed else { return }
        self.habitId = habitId
        try reload()
    }

    /// The gated check-in begun from `source`: sync is asked for the session's id first, unless a
    /// session is already open here (then refused below without asking), and told of the write after.
    func checkIn(from source: StartSource, asking sync: SessionSync) async throws -> CheckInOutcome {
        if try openRow() != nil { return try checkIn(from: source) }
        guard let id = await sync.beforeCheckIn(newId: writer.newId()) else { return .openElsewhere }
        let outcome = try checkIn(from: source, id: id)
        sync.afterCheckIn(opened: outcome == .opened)
        return outcome
    }

    /// The gated check-out: sync says when the session may close, or that it may not (nil returned,
    /// nothing written).
    func checkOut(closedBy: ClosedBy, asking sync: SessionSync) async throws -> StoredSession? {
        guard let open = try openRow() else { return nil }
        let closed: StoredSession?
        // Both writes close `open` itself: a round while sync is asked may have closed it and applied
        // another device's session, which this check-out must not touch.
        switch await sync.beforeCheckOut(open, closedBy: closedBy) {
        case .now: closed = try closeAndReload(open, at: Clock.nowMs(now()), closedBy: closedBy)
        case let .at(instant):
            // The server holds this check-out, so a round may have pulled it back and closed the row
            // first; the close is still this check-out's.
            closed = try closeAndReload(open, at: instant, closedBy: closedBy) ?? closedHere(open.id, at: instant)
        case .refused: return nil
        }
        if let closed { sync.afterCheckOut(closed) }
        return closed
    }

    /// Opens a session of the shown habit unless one is open, in the zone the device is in now.
    func checkIn(from source: StartSource = .inApp, id: String? = nil) throws -> CheckInOutcome {
        guard let habitId else { throw NoHabitShown() }
        let (outcome, opened, name): (CheckInOutcome, StoredSession?, String?) = try writer.write { db, changes in
            switch SessionRules.shared.conflictFor(openHabitId: try Sessions.open(db)?.habitId, habitId: habitId) {
            case .sameHabit: return (.alreadyOpen, nil, nil)
            case .otherHabit: return (.otherHabitOpen, nil, nil)
            default: break
            }
            let id = id ?? writer.newId()
            let row = SessionWithMeta(
                session: Shared.SessionRow(
                    id: id, habitId: habitId, startedAt: Clock.nowMs(now()), endedAt: nil, timeZone: zone().identifier
                ),
                meta: SessionMetaRow(
                    sessionId: id, startSource: source, startDeviceId: writer.deviceId,
                    endReason: nil, endSource: nil, endDeviceId: nil
                )
            )
            try row.insert(db)
            let opened = StoredSession(row)
            changes.add(.of(session: opened))
            // Only the reminder's wording: a name that cannot be read refuses no check-in.
            return (.opened, opened, recorded("SessionStore.habitName") { try Habits.byId(db, habitId)?.name } ?? nil)
        }
        do {
            try reload()
        } catch {
            Diagnostics.record("SessionStore.checkIn", error)
            if let opened { follow(open: opened, name: name) }
        }
        return outcome
    }

    private struct NoHabitShown: Error {}

    /// Closes the open session at `at` (now when nil), recording what ended it (`ClosedBy`, a CSV
    /// column). Returns the closed row, or nil when nothing was open.
    @discardableResult
    func checkOut(closedBy: ClosedBy = .inApp, at: Int64? = nil) throws -> StoredSession? {
        guard let open = try openRow() else { return nil }
        return try closeAndReload(open, at: at ?? Clock.nowMs(now()), closedBy: closedBy)
    }

    /// Closes `open` at `stopMs`; nil when it closed since.
    private func closeAndReload(_ open: StoredSession, at stopMs: Int64, closedBy: ClosedBy) throws -> StoredSession? {
        let closed = try close(open, at: stopMs, closedBy: closedBy)
        do {
            try reload()
        } catch {
            Diagnostics.record("SessionStore.checkOut", error)
            if closed != nil { follow(open: nil, name: nil) }
        }
        return closed
    }

    private func closedHere(_ id: String, at stopMs: Int64) throws -> StoredSession? {
        guard let row = try writer.database.read({ db in try Sessions.byId(db, id) }),
              row.stoppedAt == stopMs, row.endDeviceId == writer.deviceId
        else { return nil }
        return row
    }

    private func openRow() throws -> StoredSession? {
        try writer.database.read { db in try Sessions.open(db) }
    }

    private func closeForgottenSession() throws {
        guard let open = try openRow() else { return }
        let nowMs = Clock.nowMs(now())
        if nowMs >= open.dayBoundary { try close(open, at: nowMs, closedBy: .dayBoundary) }
    }

    /// Closes `session` once: the `UPDATE` carries `ended_at IS NULL`, so a second closer racing this
    /// one changes nothing and gets nil. A day boundary closes at the session's own midnight whatever
    /// `stopMs` says past it; any other close at `stopMs`, or the start if a changed clock reads
    /// earlier.
    @discardableResult
    private func close(_ session: StoredSession, at stopMs: Int64, closedBy: ClosedBy) throws -> StoredSession? {
        let row = session.closed(by: closedBy, at: stopMs, deviceId: writer.deviceId)
        return try writer.write { db, changes in
            guard try row.shared.writeEnd(db, onlyIfOpen: true) else { return nil }
            changes.add(.of(session: row))
            return row
        }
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
        let today = Clock.localDate(now(), in: zone())
        let habitId = habitId
        let (open, openName, todays, tracked) = try writer.database.read { db in
            let open = try Sessions.open(db)
            return (
                open,
                try open.flatMap { try Habits.byId(db, $0.habitId)?.name },
                try habitId.map { try Sessions.onDays(db, habitId: $0, from: today, through: today) } ?? [],
                try Bool.fetchOne(
                    db, sql: "SELECT EXISTS(SELECT 1 FROM sessions WHERE habit_id = ?)", arguments: [habitId]
                ) ?? false
            )
        }
        openSession = open
        todaySessions = todays
        hasEverTracked = tracked
        follow(open: open, name: openName)
    }

    /// Brings the widget's boundary, the session reminders and the Live Activity in line with the
    /// open session. A write whose re-read failed calls it with the row it wrote, so its outcome
    /// still reaches all three.
    private func follow(open: StoredSession?, name: String?) {
        let boundary = open?.dayBoundary
        if let id = open?.id, let boundary {
            OpenSessionBoundary.record(sessionId: id, atMs: boundary)
        } else {
            OpenSessionBoundary.clear()
        }
        reminders?.sync(open: open, dayBoundaryMs: boundary, nowMs: Clock.nowMs(now()))
        activity?.sync(open: open, habitName: name, dayBoundaryMs: boundary)
    }
}
