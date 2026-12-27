import Foundation
import GRDB
import Shared

/// What sync reads and writes of the record, as Android's `LocalRecord`: each function that writes is
/// one transaction, and what it applies from the log queues no outbox entry of its own.
@MainActor
final class LocalRecord {

    /// What applying entries changed here.
    struct Applied: Equatable {
        var opened = false
        var closed = false
        var habitsChanged = false
        /// Another device's rings or answers arrived, which the reminder plan reads.
        var remindersChanged = false

        var any: Bool { opened || closed || habitsChanged || remindersChanged }
    }

    /// What joining adds to this device.
    struct Preview: Equatable {
        let newSessions: Int
        let newHabits: Int
    }

    /// How far this device is in the account's log.
    struct Position: Equatable {
        let appliedSeq: Int64
        let anchor: Anchor
    }

    private let writer: RecordWriter
    private let now: () -> Date

    init(writer: RecordWriter, now: @escaping () -> Date = Date.init) {
        self.writer = writer
        self.now = now
    }

    private var deviceId: String { writer.deviceId }
    private var cutoff: Int64 { NudgeRecord.shared.retentionCutoff(nowMs: Clock.nowMs(now())) }

    // MARK: Position and outbox

    /// Nil while sync is not set up on this install.
    func position() throws -> Position? {
        try writer.database.read(position)
    }

    private func position(_ db: Database) throws -> Position? {
        try Row.fetchOne(db, sql: "SELECT * FROM sync_position WHERE device_id = ?", arguments: [deviceId]).map {
            Position(appliedSeq: $0["applied_seq"], anchor: Anchor(seq: $0["anchor_seq"], id: $0["anchor_id"]))
        }
    }

    func isOn() throws -> Bool { try position() != nil }

    /// The entries waiting on a push, oldest first (their ids are in order of writing).
    func outboxEntries() throws -> [OutgoingEntry] {
        try writer.database.read(outbox)
    }

    private func outbox(_ db: Database) throws -> [OutgoingEntry] {
        try Row.fetchAll(db, sql: "SELECT * FROM outbox ORDER BY id").map {
            OutgoingEntry(entryId: $0["id"], recordSchemaVersion: $0["record_schema_version"], changeSet: $0["change_set"])
        }
    }

    /// Drops the entries the server stored and moves the anchor to its newest.
    func confirm(_ ids: [String], anchor: Anchor) throws {
        try writer.database.write { db in
            for id in ids { try db.execute(sql: "DELETE FROM outbox WHERE id = ?", arguments: [id]) }
            try moveForward(db, appliedSeq: nil, anchor: anchor)
        }
    }

    func applyPage(_ entries: [IncomingEntry], appliedSeq: Int64, anchor: Anchor?) throws -> Applied {
        try writer.database.write { db in
            let applied = try merge(db, entries)
            try moveForward(db, appliedSeq: appliedSeq, anchor: anchor)
            return applied
        }
    }

    /// Sync is on from here, the account holding `sent`. What was written since `sent` was read is
    /// queued in the same transaction, since no write queues itself until the position exists. A
    /// rejoin's upload has a position already, and its writes queued.
    func start(sent: ChangeSet, appliedSeq: Int64, anchor: Anchor) throws {
        try writer.database.write { db in
            if try position(db) == nil { try queue(db, try snapshot(db).since(earlier: sent)) }
            try setPosition(db, appliedSeq, anchor)
        }
    }

    /// Sync is off: no position, and nothing waiting on a push.
    func forget() throws {
        try writer.database.write { db in try db.execute(sql: "DELETE FROM sync_position; DELETE FROM outbox") }
    }

    // MARK: Joining

    /// Joins the account `downloaded` holds: each unused habit in `matches` takes its account habit's
    /// id and values, the download is applied, and what the account lacks, or holds older, is queued.
    func join(
        _ downloaded: [IncomingEntry], matches: [String: Shared.HabitRow], appliedSeq: Int64, anchor: Anchor
    ) throws -> Applied {
        try writer.database.write { db in
            for (oldId, accountHabit) in matches {
                try db.execute(sql: "DELETE FROM nudge_events WHERE habit_id = ?", arguments: [oldId])
                try db.execute(sql: "DELETE FROM nudges WHERE habit_id = ?", arguments: [oldId])
                try db.execute(sql: "UPDATE habits SET id = ? WHERE id = ?", arguments: [accountHabit.id, oldId])
                try StoredHabit(accountHabit).put(db)
            }
            var applied = try mergeAndQueue(db, downloaded)
            try setPosition(db, appliedSeq, anchor)
            applied.habitsChanged = applied.habitsChanged || !matches.isEmpty
            return applied
        }
    }

    /// Meets an account whose log no longer matches this device's place in it: the download is applied
    /// and the whole record queued again, except habits the server holds as new or newer.
    func rejoin(_ downloaded: [IncomingEntry], appliedSeq: Int64, anchor: Anchor) throws -> Applied {
        try writer.database.write { db in
            let applied = try mergeAndQueue(db, downloaded)
            try setPosition(db, appliedSeq, anchor)
            return applied
        }
    }

    func preview(_ downloaded: [IncomingEntry]) throws -> Preview {
        let (sessions, habits) = try writer.database.read { db in
            (
                try Set(String.fetchAll(db, sql: "SELECT id FROM sessions")),
                try Set(String.fetchAll(db, sql: "SELECT id FROM habits"))
            )
        }
        let incoming = Set(downloaded.flatMap { $0.changeSet.sessions.map(\.id) })
        let newHabits = Self.latestHabits(downloaded).values.filter { $0.isActive && !habits.contains($0.id) }
        return Preview(newSessions: incoming.subtracting(sessions).count, newHabits: newHabits.count)
    }

    func habitsForJoin() throws -> [AccountJoin.LocalHabit] {
        try writer.database.read { db in
            let used = try Set(String.fetchAll(db, sql: "SELECT DISTINCT habit_id FROM sessions"))
            return try Habits.all(db).map { AccountJoin.LocalHabit(row: $0.shared, hasSessions: used.contains($0.id)) }
        }
    }

    // MARK: Reading

    /// The whole record, its reminder history cut to what every device keeps.
    func snapshot() throws -> ChangeSet {
        try writer.database.read(snapshot)
    }

    private func snapshot(_ db: Database) throws -> ChangeSet {
        let sessions = try Sessions.all(db).map(\.shared)
        return ChangeSet(
            habits: try Habits.all(db).map(\.shared), sessions: sessions.map(\.session), sessionMeta: sessions.map(\.meta),
            nudges: try Nudges.due(db, sinceMs: cutoff), nudgeEvents: try Nudges.allEvents(db, sinceMs: cutoff)
        )
    }

    func sessionCount() throws -> Int {
        try writer.database.read { db in try Int.fetchOne(db, sql: "SELECT COUNT(*) FROM sessions") ?? 0 }
    }

    func openSession() throws -> StoredSession? { try writer.database.read(Sessions.open) }

    func isClosedHere(_ sessionId: String) throws -> Bool {
        try writer.database.read { db in try Sessions.byId(db, sessionId)?.stoppedAt != nil }
    }

    // MARK: Writing

    /// Applies `entries` by the shared `RecordMerge`: closes before inserts, so a session handed over
    /// makes way for the one that takes its place.
    private func merge(
        _ db: Database, _ entries: [IncomingEntry], aboutToQueue: Set<String> = []
    ) throws -> Applied {
        guard !entries.isEmpty else { return Applied() }
        let named = RecordMerge.shared.named(entries: entries)
        var sessions: [String: SessionWithMeta] = [:]
        for id in named.sessionIds { sessions[id] = try Sessions.byId(db, id)?.shared }
        if let open = try Sessions.open(db) { sessions[open.id] = open.shared }
        var eventIds = Set<String>()
        for id in named.eventIds
        where try Bool.fetchOne(db, sql: "SELECT EXISTS(SELECT 1 FROM nudge_events WHERE id = ?)", arguments: [id]) == true {
            eventIds.insert(id)
        }
        let base = MergeBase(
            habits: Dictionary(uniqueKeysWithValues: try Habits.all(db).map { ($0.id, $0.shared) }),
            sessions: sessions,
            nudgeKeys: Set(try Nudges.due(db, sinceMs: .min).map(\.key)),
            eventIds: eventIds,
            pendingHabitIds: try pendingHabitIds(db).union(aboutToQueue),
            deviceId: deviceId,
            retentionCutoffMs: cutoff
        )
        let plan = RecordMerge.shared.plan(base: base, entries: entries)
        for habit in plan.habits { try StoredHabit(habit).put(db) }
        for update in plan.updates { try update.writeEnd(db, onlyIfOpen: false) }
        for insert in plan.inserts { try insert.insert(db) }
        for nudge in plan.nudges { try Nudges.insert(db, nudge) }
        for event in plan.events { try Nudges.insert(db, event) }
        return Applied(
            opened: plan.inserts.contains { $0.session.endedAt == nil },
            closed: !plan.closedOpenSessions(base: base).isEmpty,
            habitsChanged: !plan.habits.isEmpty,
            remindersChanged: !plan.nudges.isEmpty || !plan.events.isEmpty
        )
    }

    /// The habits with a write of this device's own still waiting, which an older one never overwrites.
    private func pendingHabitIds(_ db: Database) throws -> Set<String> {
        Set(try outbox(db).flatMap { entry -> [String] in
            let decoded = RecordCodec.shared.decode(
                text: entry.changeSet, recordSchemaVersion: entry.recordSchemaVersion
            )
            return (decoded as? RecordCodecDecodedValid)?.changeSet.habits.map(\.id) ?? []
        })
    }

    /// Merges the account's whole record and queues this one, less the habits the account holds as new
    /// or newer. A habit edited later here keeps its edit.
    private func mergeAndQueue(_ db: Database, _ downloaded: [IncomingEntry]) throws -> Applied {
        let account = Self.latestHabits(downloaded)
        let newer = RecordMerge.shared.newerHere(held: try Habits.all(db).map(\.shared), account: account)
        let applied = try merge(db, downloaded, aboutToQueue: newer)
        let record = try snapshot(db)
        let habits = record.habits.filter { account[$0.id] == nil || newer.contains($0.id) }
        for part in try record.split(habits: habits) { try writer.queue(db, part) }
        return applied
    }

    private func queue(_ db: Database, _ changes: ChangeSet) throws {
        for part in try changes.split() { try writer.queue(db, part) }
    }

    private func setPosition(_ db: Database, _ appliedSeq: Int64, _ anchor: Anchor) throws {
        try db.execute(sql: "DELETE FROM sync_position")
        try db.execute(
            sql: "INSERT INTO sync_position (device_id, applied_seq, anchor_seq, anchor_id) VALUES (?, ?, ?, ?)",
            arguments: [deviceId, appliedSeq, anchor.seq, anchor.id]
        )
    }

    /// Moves the position on, never back.
    private func moveForward(_ db: Database, appliedSeq: Int64?, anchor: Anchor?) throws {
        guard let held = try position(db) else { return }
        let next = anchor.flatMap { $0.seq > held.anchor.seq ? $0 : nil } ?? held.anchor
        try db.execute(
            sql: "UPDATE sync_position SET applied_seq = ?, anchor_seq = ?, anchor_id = ?",
            arguments: [max(held.appliedSeq, appliedSeq ?? held.appliedSeq), next.seq, next.id]
        )
    }

    /// Each habit's last row in the log's order.
    static func latestHabits(_ entries: [IncomingEntry]) -> [String: Shared.HabitRow] {
        entries.sorted { $0.seq < $1.seq }.flatMap(\.changeSet.habits)
            .reduce(into: [:]) { $0[$1.id] = $1 }
    }
}
