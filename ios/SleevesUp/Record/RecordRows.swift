import Foundation
import GRDB
import Shared

/// One session and its meta, as the record holds them. A row with no `stoppedAt` is the open session;
/// there is at most one. Its day, length and close are derived by the shared `RecordDays`, never stored.
struct StoredSession: Equatable, Sendable, FetchableRecord {

    let id: String
    let habitId: String
    let startedAt: Int64
    let stoppedAt: Int64?
    let timeZone: String
    let startSource: String?
    let startDeviceId: String?
    let endReason: String?
    let endSource: String?
    let endDeviceId: String?
    /// The session's day: its start's date in its own zone, `yyyy-MM-dd`.
    let dateKey: String

    /// Every column of a session with its meta's; `s` names the session in a `WHERE`.
    static let select = """
        SELECT s.*, m.start_source, m.start_device_id, m.end_reason, m.end_source, m.end_device_id
        FROM sessions s LEFT JOIN session_meta m ON m.session_id = s.id
        """

    init(row: Row) {
        id = row["id"]
        habitId = row["habit_id"]
        startedAt = row["started_at"]
        stoppedAt = row["ended_at"]
        timeZone = row["time_zone"]
        startSource = row["start_source"]
        startDeviceId = row["start_device_id"]
        endReason = row["end_reason"]
        endSource = row["end_source"]
        endDeviceId = row["end_device_id"]
        dateKey = RecordDays.shared.dayOf(startedAt: startedAt, timeZone: timeZone).description()
    }

    init(_ row: SessionWithMeta) {
        id = row.session.id
        habitId = row.session.habitId
        startedAt = row.session.startedAt
        stoppedAt = row.session.endedAt?.int64Value
        timeZone = row.session.timeZone
        startSource = row.meta.startSource?.key
        startDeviceId = row.meta.startDeviceId
        endReason = row.meta.endReason?.key
        endSource = row.meta.endSource?.key
        endDeviceId = row.meta.endDeviceId
        dateKey = RecordDays.shared.dayOf(session: row.session).description()
    }

    /// The row as the shared code reads it.
    var shared: SessionWithMeta {
        SessionWithMeta(
            session: Shared.SessionRow(
                id: id, habitId: habitId, startedAt: startedAt,
                endedAt: stoppedAt.map { KotlinLong(value: $0) }, timeZone: timeZone
            ),
            meta: SessionMetaRow(
                sessionId: id,
                startSource: StartSource.entries.first { $0.key == startSource },
                startDeviceId: startDeviceId,
                endReason: EndReason.entries.first { $0.key == endReason },
                endSource: EndSource.entries.first { $0.key == endSource },
                endDeviceId: endDeviceId
            )
        )
    }

    /// Its length, or nil while it is open.
    var duration: Int64? { stoppedAt.map { max($0 - startedAt, 0) } }

    /// The instant its day ends, in the zone it was checked in under.
    var dayBoundary: Int64 { RecordDays.shared.midnightOf(startedAt: startedAt, timeZone: timeZone) }

    /// What closed it, or nil while it is open.
    var closedBy: ClosedBy? { RecordDays.shared.closedBy(meta: shared.meta) }
}

extension StoredSession {

    /// The row as a close by `closedBy` at `stopMs` leaves it, on the device `deviceId`; a handover is
    /// no device's.
    func closed(by closedBy: ClosedBy, at stopMs: Int64, deviceId: String) -> StoredSession {
        let (reason, source) = closedBy.end
        let end = reason == .dayBoundary ? min(stopMs, dayBoundary) : stopMs
        let row = shared
        return StoredSession(SessionWithMeta(
            session: Shared.SessionRow(
                id: id, habitId: habitId, startedAt: startedAt, endedAt: KotlinLong(value: max(end, startedAt)),
                timeZone: timeZone
            ),
            meta: SessionMetaRow(
                sessionId: id, startSource: row.meta.startSource, startDeviceId: startDeviceId,
                endReason: reason, endSource: source, endDeviceId: reason == .handover ? nil : deviceId
            )
        ))
    }
}

extension ClosedBy {
    /// How a close is recorded: why it ended, and which control ended it.
    var end: (reason: EndReason, source: EndSource?) {
        switch self {
        case .dayBoundary: (.dayBoundary, nil)
        case .handover: (.handover, nil)
        case .widget: (.checkedOut, .widget)
        case .timerNotification: (.checkedOut, .timerNotification)
        case .reminderNotification: (.checkedOut, .sessionReminder)
        default: (.checkedOut, .inApp)
        }
    }
}

extension SessionWithMeta {

    func insert(_ db: Database) throws {
        try db.execute(
            sql: "INSERT INTO sessions (id, habit_id, started_at, ended_at, time_zone) VALUES (?, ?, ?, ?, ?)",
            arguments: [session.id, session.habitId, session.startedAt, session.endedAt?.int64Value, session.timeZone]
        )
        try db.execute(
            sql: """
                INSERT INTO session_meta
                    (session_id, start_source, start_device_id, end_reason, end_source, end_device_id)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
            arguments: [
                session.id, meta.startSource?.key, meta.startDeviceId, meta.endReason?.key, meta.endSource?.key,
                meta.endDeviceId,
            ]
        )
    }

    /// Writes the row's end over the held one. False, writing nothing, when `onlyIfOpen` and the held
    /// one has closed.
    @discardableResult
    func writeEnd(_ db: Database, onlyIfOpen: Bool) throws -> Bool {
        try db.execute(
            sql: "UPDATE sessions SET ended_at = ? WHERE id = ?" + (onlyIfOpen ? " AND ended_at IS NULL" : ""),
            arguments: [session.endedAt?.int64Value, session.id]
        )
        guard db.changesCount > 0 else { return false }
        try db.execute(
            sql: "UPDATE session_meta SET end_reason = ?, end_source = ?, end_device_id = ? WHERE session_id = ?",
            arguments: [meta.endReason?.key, meta.endSource?.key, meta.endDeviceId, session.id]
        )
        return true
    }
}

/// The reads of `sessions` more than one store makes.
enum Sessions {

    static func open(_ db: Database) throws -> StoredSession? {
        try StoredSession.fetchOne(db, sql: StoredSession.select + " WHERE s.ended_at IS NULL LIMIT 1")
    }

    static func byId(_ db: Database, _ id: String) throws -> StoredSession? {
        try StoredSession.fetchOne(db, sql: StoredSession.select + " WHERE s.id = ?", arguments: [id])
    }

    static func all(_ db: Database) throws -> [StoredSession] {
        try StoredSession.fetchAll(db, sql: StoredSession.select + " ORDER BY s.started_at ASC, s.id ASC")
    }

    /// The sessions whose own day falls from `first` to `last`, of `habitId` or of every habit, in
    /// start order. No day is stored, so the read takes the widened instant window and keeps those
    /// whose derived day is inside.
    static func onDays(
        _ db: Database, habitId: String?, from first: Kotlinx_datetimeLocalDate, through last: Kotlinx_datetimeLocalDate
    ) throws -> [StoredSession] {
        let window = RecordDays.shared.window(from: first, to: last)
        let days = first.description()...max(first.description(), last.description())
        return try StoredSession.fetchAll(
            db,
            sql: StoredSession.select + """
                 WHERE s.started_at BETWEEN ? AND ? AND (? IS NULL OR s.habit_id = ?)
                ORDER BY s.started_at ASC, s.id ASC
                """,
            arguments: [window.first, window.last, habitId, habitId]
        ).filter { days.contains($0.dateKey) }
    }

    /// The day of `habitId`'s first session, or nil before it has one.
    static func trackingStart(_ db: Database, habitId: String) throws -> String? {
        try StoredSession.fetchOne(
            db, sql: StoredSession.select + " WHERE s.habit_id = ? ORDER BY s.started_at ASC, s.id ASC LIMIT 1",
            arguments: [habitId]
        )?.dateKey
    }

    /// The latest day before `today` holding a session of `habitId`. Reads back more sessions than any
    /// zone shift could reorder.
    static func lastDay(
        _ db: Database, habitId: String, before today: Kotlinx_datetimeLocalDate
    ) throws -> String? {
        let key = today.description()
        return try StoredSession.fetchAll(
            db,
            sql: StoredSession.select + " WHERE s.habit_id = ? AND s.started_at <= ? ORDER BY s.started_at DESC LIMIT 16",
            arguments: [habitId, RecordDays.shared.window(from: today, to: today).last]
        ).map(\.dateKey).filter { $0 < key }.max()
    }
}

/// One row of `habits`. A class because the shared habit rules take `HabitFacts`, an Objective-C
/// protocol only a class can adopt; it is immutable, and a write reads a fresh one.
final class StoredHabit: NSObject, HabitFacts, FetchableRecord, @unchecked Sendable {

    let shared: Shared.HabitRow

    init(_ shared: Shared.HabitRow) {
        self.shared = shared
    }

    init(row: Row) {
        let status: String = row["status"]
        shared = Shared.HabitRow(
            id: row["id"], name: row["name"], status: HabitStatus.entries.first { $0.key == status } ?? .active,
            reminderTime: row["reminder_time"], snoozeDuration: row["snooze_duration"],
            createdAt: row["created_at"], updatedAt: row["updated_at"]
        )
    }

    var id: String { shared.id }
    /// Nil while the habit is owed a name: only the seed habit starts that way.
    var name: String? { shared.name }
    var archived: Bool { !shared.isActive }
    /// When it was archived, nil while active: its last write, since the record keeps no date of its own
    /// for the archive and nothing edits an archived habit.
    var archivedAt: Int64? { archived ? shared.updatedAt : nil }
    var createdAt: Int64 { shared.createdAt }
    /// The minute of the day its first reminder rings at.
    var reminderMinute: Int { Int(shared.reminderMinute) }
    /// How long after a Snooze, a tap or the day's first ring it rings again.
    var snoozeMinutes: Int { Int(shared.snoozeMinutes) }
    var slot: ReminderSlot { ReminderSlot(habitUuid: id, minute: shared.reminderMinute) }

    override func isEqual(_ object: Any?) -> Bool { (object as? StoredHabit)?.shared == shared }
    override var hash: Int { shared.hash }

    /// The habit with the values given, as a write puts it back.
    func with(
        name: String? = nil, archived: Bool? = nil, reminderMinute: Int? = nil, snoozeMinutes: Int? = nil,
        updatedAt: Int64
    ) -> StoredHabit {
        StoredHabit(Shared.HabitRow(
            id: id, name: name ?? self.name,
            status: archived ?? self.archived ? .archived : .active,
            reminderTime: reminderMinute.map(Self.time) ?? shared.reminderTime,
            snoozeDuration: snoozeMinutes.map(Self.snooze) ?? shared.snoozeDuration,
            createdAt: createdAt, updatedAt: updatedAt
        ))
    }

    static func time(_ minute: Int) -> String {
        RecordFormats.shared.reminderTime(minuteOfDay: NudgeSchedule.shared.clampMinute(minute: Int32(clamping: minute)))
    }

    static func snooze(_ minutes: Int) -> String {
        RecordFormats.shared.snoozeDuration(minutes: NudgeConfig.shared.snoozeMinutes(stored: Int32(clamping: minutes)))
    }

    /// Writes the row whole, replacing the one with its id.
    func put(_ db: Database) throws {
        try db.execute(
            sql: """
                INSERT INTO habits (id, name, status, reminder_time, snooze_duration, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (id) DO UPDATE SET name = excluded.name, status = excluded.status,
                    reminder_time = excluded.reminder_time, snooze_duration = excluded.snooze_duration,
                    created_at = excluded.created_at, updated_at = excluded.updated_at
                """,
            arguments: [
                id, name, shared.status.key, shared.reminderTime, shared.snoozeDuration, createdAt, shared.updatedAt,
            ]
        )
    }
}

/// The reads of `habits` more than one store makes, in the order every device shares: creation time,
/// then id.
enum Habits {

    static func all(_ db: Database) throws -> [StoredHabit] {
        try StoredHabit.fetchAll(db, sql: "SELECT * FROM habits ORDER BY created_at ASC, id ASC")
    }

    static func active(_ db: Database) throws -> [StoredHabit] { try all(db).filter { !$0.archived } }

    static func byId(_ db: Database, _ id: String) throws -> StoredHabit? {
        try StoredHabit.fetchOne(db, sql: "SELECT * FROM habits WHERE id = ?", arguments: [id])
    }
}
