import Foundation
import GRDB
import Shared

/// This device's record as a `SyncRecord`, and the writes that make it match a merged one, as
/// Android's `LocalRecord`. What the record has no column for (who checked a session in or out, its
/// zone, a habit's last edit) comes from `known`, the server's last copy, through the shared
/// `SyncRows`, so it is decided exactly as on Android.
@MainActor
struct LocalRecord {
    let database: DatabaseQueue
    let sessions: SessionStore
    let settings: ReminderSettings
    let zones: SessionZones
    let zone: () -> TimeZone
    let now: () -> Date

    /// What `apply` wrote, so the caller knows which side effects to run.
    struct Applied: Equatable {
        var opened = false
        var closed = false
        var habitsChanged = false

        var anything: Bool { opened || closed || habitsChanged }
    }

    func read(deviceId: String, known: SyncRecord) throws -> SyncRecord {
        let habits = try database.read { db in try HabitRow.fetchAll(db, sql: "SELECT * FROM habits") }
        let habitUuids = Dictionary(uniqueKeysWithValues: habits.map { ($0.id, $0.uuid) })
        let knownSessions = Dictionary(known.sessions.map { ($0.uuid, $0) }, uniquingKeysWith: { first, _ in first })
        let knownHabits = Dictionary(known.habits.map { ($0.uuid, $0) }, uniquingKeysWith: { first, _ in first })
        let records = try sessions.allSessions().compactMap { row -> SyncSession? in
            guard let habitUuid = habitUuids[row.habitId] else { return nil }
            let openZone = row.stoppedAt == nil ? row.id.flatMap(zones.zone(of:)) : nil
            let fresh = SyncSession(
                uuid: row.uuid, habitUuid: habitUuid, startedAt: row.startedAt, dateKey: row.dateKey,
                zone: (openZone ?? zone()).identifier, startedOn: deviceId,
                stoppedAt: row.stoppedAt.map { KotlinLong(value: $0) }, closedBy: row.closedBy,
                closedOn: row.stoppedAt == nil ? nil : deviceId
            )
            return SyncRows.shared.session(fresh: fresh, known: knownSessions[row.uuid])
        }
        let nowMs = Clock.nowMs(now())
        let syncHabits = habits.map { habit in
            SyncRows.shared.habit(
                current: SyncHabit(
                    uuid: habit.uuid, name: habit.name, archived: habit.archived, createdAt: habit.createdAt,
                    reminderMinute: Int32(settings.minute(habit.uuid)),
                    snoozeMinutes: Int32(settings.snoozeMinutes(habit.uuid)), editedAt: 0, editedBy: deviceId
                ),
                known: knownHabits[habit.uuid], deviceId: deviceId, nowMs: nowMs
            )
        }
        return SyncRecord(sessions: records, habits: syncHabits)
    }

    /// On joining `account`: the account habit the seed habit becomes (`SyncJoin`), or nil.
    func seedTarget(deviceId: String, account: SyncRecord) throws -> SyncHabit? {
        guard let seed = try database.read({ db in
            try String.fetchOne(db, sql: "SELECT uuid FROM habits WHERE id = ?", arguments: [RecordDatabase.seedHabitId])
        }) else { return nil }
        return SyncJoin.shared.seedTarget(seedUuid: seed, local: try read(deviceId: deviceId, known: account), account: account)
    }

    /// The seed habit takes `target`'s identity: uuid, name, reminder time and snooze length.
    func adoptSeed(_ target: SyncHabit) throws {
        try database.write { db in
            try db.execute(
                sql: "UPDATE habits SET uuid = ?, name = ?, archived = ?, created_at = ? WHERE id = ?",
                arguments: [target.uuid, target.name, target.archived, target.createdAt, RecordDatabase.seedHabitId]
            )
        }
        settings.setMinute(Int(target.reminderMinute), for: target.uuid)
        settings.setSnoozeMinutes(Int(target.snoozeMinutes), for: target.uuid)
    }

    /// Writes `changes`: habits first, so a session's habit is here before it is; then closes, so the
    /// session open here is closed before another device's open one arrives. A change naming an
    /// ending this build does not know is skipped; such an ending comes with a newer
    /// `SyncCodec.FORMAT`, which this build does not read.
    func apply(_ changes: [SyncMergeLocalChange]) throws -> Applied {
        var applied = Applied()
        for case let put as SyncMergeLocalChangePutHabit in changes {
            try putHabit(put.habit)
            applied.habitsChanged = true
        }
        for change in changes {
            if let close = change as? SyncMergeLocalChangeCloseSession {
                guard let by = ClosedBy.companion.fromStored(value: close.closedBy) else { continue }
                if try sessions.closeSynced(uuid: close.uuid, at: close.stoppedAt, closedBy: by) != nil {
                    applied.closed = true
                }
            } else if let restamp = change as? SyncMergeLocalChangeRestampClose {
                guard let by = ClosedBy.companion.fromStored(value: restamp.closedBy) else { continue }
                try sessions.restampClose(uuid: restamp.uuid, at: restamp.stoppedAt, closedBy: by)
            }
        }
        for case let insert as SyncMergeLocalChangeInsertSession in changes {
            if let row = try adopt(insert.session), row.stoppedAt == nil { applied.opened = true }
        }
        if try keepArchiveRules() { applied.habitsChanged = true }
        return applied
    }

    /// `HabitWrites.archiveRefusal`'s rules, which a merge does not know, as Android's
    /// `LocalRecord`: two devices apart may each archive a habit the other still needed. The habit
    /// with the open session is restored, and when no habit is left active, the newest is (creation
    /// time, then uuid, so every device picks the same one). The restore reads as an edit made here
    /// and syncs as one. True when it restored a habit.
    private func keepArchiveRules() throws -> Bool {
        try database.write { db in
            let habits = try HabitRow.fetchAll(db, sql: "SELECT * FROM habits")
            let running = try Int64.fetchOne(db, sql: "SELECT habit_id FROM sessions WHERE stopped_at IS NULL LIMIT 1")
            let newest = habits.max { ($0.createdAt, $0.uuid) < ($1.createdAt, $1.uuid) }
            guard let restore = habits.first(where: { $0.id == running && $0.archived })
                ?? (habits.allSatisfy(\.archived) ? newest : nil)
            else { return false }
            try db.execute(sql: "UPDATE habits SET archived = 0 WHERE id = ?", arguments: [restore.id])
            return true
        }
    }

    private func putHabit(_ habit: SyncHabit) throws {
        try database.write { db in
            let held = try Bool.fetchOne(db, sql: "SELECT EXISTS(SELECT 1 FROM habits WHERE uuid = ?)", arguments: [habit.uuid]) ?? false
            if held {
                try db.execute(
                    sql: "UPDATE habits SET name = ?, archived = ? WHERE uuid = ?",
                    arguments: [habit.name, habit.archived, habit.uuid]
                )
            } else {
                try db.execute(
                    sql: "INSERT INTO habits (uuid, name, archived, created_at) VALUES (?, ?, ?, ?)",
                    arguments: [habit.uuid, habit.name, habit.archived, habit.createdAt]
                )
            }
        }
        settings.setMinute(Int(habit.reminderMinute), for: habit.uuid)
        settings.setSnoozeMinutes(Int(habit.snoozeMinutes), for: habit.uuid)
    }

    private func adopt(_ session: SyncSession) throws -> SessionRow? {
        guard let habitId = try database.read({ db in
            try Int64.fetchOne(db, sql: "SELECT id FROM habits WHERE uuid = ?", arguments: [session.habitUuid])
        }) else { return nil }
        if let stored = session.closedBy, ClosedBy.companion.fromStored(value: stored) == nil { return nil }
        let stoppedAt = session.stoppedAt?.int64Value
        let row = SessionRow(
            id: nil, startedAt: session.startedAt, stoppedAt: stoppedAt,
            duration: stoppedAt.map { SessionRules.shared.durationMs(startedAtMs: session.startedAt, stoppedAtMs: $0) },
            dateKey: session.dateKey, closedBy: session.closedBy, habitId: habitId, uuid: session.uuid
        )
        return try sessions.adoptSynced(row, zone: TimeZone(identifier: session.zone()) ?? zone())
    }
}
