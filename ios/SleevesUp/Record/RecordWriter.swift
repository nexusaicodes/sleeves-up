import Foundation
import GRDB
import Shared

/// Every local write of the record, as Android's `RecordWriter`: one transaction, and while sync is on
/// (a `sync_position` row exists) one outbox entry holding every row the write made, in the same
/// transaction, so a crash keeps both or neither. A merge's writes and sync's bookkeeping go straight
/// to `database`: they write no entry.
@MainActor
final class RecordWriter {

    /// The rows a write collects for its outbox entry.
    final class Changes {
        fileprivate(set) var changeSet = ChangeSet.empty

        func add(_ rows: ChangeSet) { changeSet = changeSet.plus(other: rows) }
    }

    let database: DatabaseQueue
    let deviceId: String
    /// Tells sync an entry waits, after the transaction commits.
    var onQueued: () -> Void = {}

    private let minter: Uuid7.Minter

    init(database: DatabaseQueue, deviceId: String, now: @escaping () -> Date = Date.init) {
        self.database = database
        self.deviceId = deviceId
        minter = Uuid7.Minter(clock: { KotlinLong(value: max(Clock.nowMs(now()), 0)) })
    }

    /// A new id, later in order than every one before it.
    func newId() -> String { minter.next() }

    func write<T>(_ block: (Database, Changes) throws -> T) throws -> T {
        let (value, queued) = try database.write { db in
            let changes = Changes()
            let value = try block(db, changes)
            guard !changes.changeSet.isEmpty,
                  try Bool.fetchOne(db, sql: "SELECT EXISTS(SELECT 1 FROM sync_position)") ?? false
            else { return (value, false) }
            try queue(db, changes.changeSet)
            return (value, true)
        }
        if queued { onQueued() }
        return value
    }

    /// Writes `changeSet` as outbox entries, split within an entry's limit; inside a transaction.
    func queue(_ db: Database, _ changeSet: ChangeSet) throws {
        let text = try RecordCodec.shared.encode(changeSet: changeSet)
        let texts = text.utf8.count <= Int(OutboxSplit.shared.MAX_CHANGE_SET_BYTES)
            ? [text] : try changeSet.split().map { try RecordCodec.shared.encode(changeSet: $0) }
        for entry in texts {
            try db.execute(
                sql: "INSERT INTO outbox (id, change_set, record_schema_version) VALUES (?, ?, ?)",
                arguments: [newId(), entry, RecordSchema.shared.VERSION]
            )
        }
    }
}

extension ChangeSet {

    static var empty: ChangeSet { ChangeSet(habits: [], sessions: [], sessionMeta: [], nudges: [], nudgeEvents: []) }

    static func of(habits: [StoredHabit]) -> ChangeSet {
        ChangeSet(habits: habits.map(\.shared), sessions: [], sessionMeta: [], nudges: [], nudgeEvents: [])
    }

    static func of(session: StoredSession) -> ChangeSet {
        let row = session.shared
        return ChangeSet(habits: [], sessions: [row.session], sessionMeta: [row.meta], nudges: [], nudgeEvents: [])
    }

    static func of(nudges: [NudgeRow], events: [NudgeEventRow]) -> ChangeSet {
        ChangeSet(habits: [], sessions: [], sessionMeta: [], nudges: nudges, nudgeEvents: events)
    }

    /// The set in parts within an entry's limit, never parting rows that apply together; `habits`
    /// names the habits to take, all of them when nil.
    func split(habits: [Shared.HabitRow]? = nil) throws -> [ChangeSet] {
        try OutboxSplit.shared.split(
            habits: habits ?? self.habits, sessions: sessionsWithMeta,
            nudges: OutboxSplit.shared.groupNudges(nudges: nudges, events: nudgeEvents),
            maxBytes: OutboxSplit.shared.MAX_CHANGE_SET_BYTES
        )
    }
}
