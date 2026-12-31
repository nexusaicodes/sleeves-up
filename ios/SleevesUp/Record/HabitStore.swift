import Foundation
import GRDB
import Observation
import Shared

/// The habits and which one the app is showing, with every habit write, as Android's
/// `HabitRepository`. Each write is one transaction through `RecordWriter` that re-reads its rows and
/// asks the shared `HabitRules`, `HabitWrites` and `NudgeSchedule`, so it refuses exactly what Android
/// refuses, whatever the screen that asked had drawn: **no two active habits hold one reminder
/// minute**. Every write is the whole row with `updated_at` = now, the unit the merge compares.
///
/// The selection lives in `settings`, outside the record: a hint, with what is shown derived from it.
@MainActor
@Observable
final class HabitStore {

    /// What a habit write did.
    enum Edit: Equatable {
        /// Written; `movedToMinute` is set when a restore moved its reminder off a taken minute.
        case saved(StoredHabit, movedToMinute: Int?)
        case rejected(NameProblem)
        /// Another active habit, `by`, holds the reminder minute asked for; nothing was written.
        case timeTaken(by: StoredHabit)
        /// No habit has the id; nothing was written.
        case missing
    }

    /// Active habits in the order every device shares, the switcher's order.
    private(set) var active: [StoredHabit] = []
    private(set) var archived: [StoredHabit] = []
    /// The habit every screen shows: the running habit while a session is open, otherwise the
    /// stored choice, falling back to the first active habit. With none active it is an archived one,
    /// so its record stays readable (`HabitRules.shownHabit`).
    private(set) var selected: StoredHabit?
    /// The habit with the open session, which locks the selection to it.
    private(set) var runningHabitId: String?
    /// Whether `needingName` has never held a session: a fresh install's seed, which first run may
    /// swap for an account's habits by signing in.
    private(set) var needingNameIsFresh = false

    let settings: SettingsStore

    private let writer: RecordWriter
    private let now: () -> Date

    init(stores: RecordStores, now: @escaping () -> Date = Date.init) {
        settings = stores.settings
        writer = stores.writer
        self.now = now
    }

    /// The first active habit still owed a name, which the naming step asks for.
    var needingName: StoredHabit? { active.first { $0.name == nil } }

    /// The habit with the open session, archived too: another device may have archived the habit whose
    /// session is open here.
    var running: StoredHabit? { (active + archived).first { $0.id == runningHabitId } }

    /// Whether the selection is locked to a running session.
    var isLocked: Bool { runningHabitId != nil }

    func reload() throws {
        let (all, running, used) = try writer.database.read { db in
            (
                try Habits.all(db),
                try Sessions.open(db)?.habitId,
                try Set(String.fetchAll(db, sql: "SELECT DISTINCT habit_id FROM sessions"))
            )
        }
        active = all.filter { !$0.archived }
        archived = all.filter(\.archived)
        runningHabitId = running
        needingNameIsFresh = needingName.map { !used.contains($0.id) } ?? false
        selected = HabitRules.shared.shownHabit(
            storedId: settings.selectedHabitId, runningHabitId: running, habits: all,
            changedAt: { KotlinLong(value: ($0 as? StoredHabit)?.shared.updatedAt ?? 0) }
        ) as? StoredHabit
    }

    /// Stores `habitId` as the selection. False, storing nothing, when another habit is running or
    /// the habit is not active.
    @discardableResult
    func select(_ habitId: String) throws -> Bool {
        let can = try writer.database.read { db in
            HabitWrites.shared.canSelect(
                target: try Habits.byId(db, habitId), runningHabitId: try Sessions.open(db)?.habitId
            )
        }
        if can { settings.selectedHabitId = habitId }
        try reload()
        return can
    }

    /// The nearest minute to `preferred` that no active habit other than `excluding` holds.
    func freeMinute(near preferred: Int = Int(NudgeSchedule.shared.DEFAULT_MINUTE), excluding: String? = nil) -> Int {
        Int(NudgeSchedule.shared.freeMinute(
            preferred: Int32(preferred), slots: active.map(\.slot), forUuid: excluding
        ))
    }

    /// The active habit other than `excluding` already holding `minute`, or nil when it is free.
    func holder(of minute: Int, excluding: String?) -> StoredHabit? {
        Self.clash(minute, active, excluding: excluding)
    }

    /// Creates a habit from `draft`, refused when its name or its minute is. The selection stays where it is,
    /// unless the stored one names no active habit (`HabitWrites.takesSelection`), when the new habit takes
    /// it.
    func create(_ draft: HabitDraft) throws -> Edit {
        let before = try writer.database.read(Habits.active)
        let edit: Edit = try writer.write { db, changes in
            let active = try Habits.active(db)
            if let problem = HabitRules.shared.nameProblem(name: draft.name, activeHabits: active, forId: nil) {
                return .rejected(problem)
            }
            if let holder = Self.clash(draft.minute, active, excluding: nil) { return .timeTaken(by: holder) }
            let nowMs = Clock.nowMs(now())
            let habit = StoredHabit(Shared.HabitRow(
                id: writer.newId(), name: HabitRules.shared.normalise(name: draft.name), status: .active,
                reminderTime: StoredHabit.time(draft.minute), snoozeDuration: StoredHabit.snooze(draft.snooze),
                createdAt: nowMs, updatedAt: nowMs
            ))
            try habit.put(db)
            changes.add(.of(habits: [habit]))
            return .saved(habit, movedToMinute: nil)
        }
        if case let .saved(habit, _) = edit { takeSelectionIfStale(habit.id, wasActive: before) }
        try reload()
        return edit
    }

    /// Stores `draft` on `habitId`; the name and the minute are checked before either is written. A draft
    /// that changes nothing writes nothing, so an editor that only turned the reminders on leaves
    /// `updated_at`, and with it today's reminders, alone.
    func edit(_ habitId: String, _ draft: HabitDraft) throws -> Edit {
        try change(habitId) { habit, active in
            if let problem = HabitRules.shared.nameProblem(name: draft.name, activeHabits: active, forId: habitId) {
                return .unwritten(.rejected(problem))
            }
            if !habit.archived, let holder = Self.clash(draft.minute, active, excluding: habitId) {
                return .unwritten(.timeTaken(by: holder))
            }
            if draft.sameAs(stored: habit.draft) { return .unwritten(.saved(habit, movedToMinute: nil)) }
            return .put(habit.with(
                name: HabitRules.shared.normalise(name: draft.name),
                reminderMinute: draft.minute, snoozeMinutes: draft.snooze,
                updatedAt: Clock.nowMs(now())
            ))
        }
    }

    /// Names `habitId` and sets the time it rings (first run's naming step); its snooze length stays.
    func name(_ habitId: String, _ name: String, minute: Int) throws -> Edit {
        let snooze = (active + archived).first { $0.id == habitId }?.snoozeMinutes
        return try edit(habitId, HabitDraft(name: name, minute: minute, snooze: snooze))
    }

    /// Puts `habitId` away. Its sessions stay exactly as they are, and the selection moves off it.
    func archive(_ habitId: String) throws -> ArchiveResult {
        let (result, wasActive): (ArchiveResult, [StoredHabit]) = try writer.write { db, changes in
            let active = try Habits.active(db)
            if let refusal = HabitWrites.shared.archiveRefusal(
                habitId: habitId, runningHabitId: try Sessions.open(db)?.habitId
            ) {
                return (refusal, active)
            }
            guard let habit = try Habits.byId(db, habitId) else { return (.archived, active) }
            let put = habit.with(archived: true, updatedAt: Clock.nowMs(now()))
            try put.put(db)
            changes.add(.of(habits: [put]))
            return (.archived, active)
        }
        if result == .archived, let next = HabitWrites.shared.selectionAfterArchive(
            habitId: habitId, selectedId: settings.selectedHabitId, activeHabits: wasActive
        ) {
            settings.selectedHabitId = next
        }
        try reload()
        return result
    }

    /// Brings `habitId` back, refused when an active habit has taken its name since. One that took its
    /// reminder minute keeps it: the restored habit moves to the nearest free minute in the same write.
    func restore(_ habitId: String) throws -> Edit {
        let before = try writer.database.read(Habits.active)
        let edit = try change(habitId) { habit, active in
            if let problem = HabitWrites.shared.restoreProblem(habit: habit, activeHabits: active) {
                return .unwritten(.rejected(problem))
            }
            let moved = Self.clash(habit.reminderMinute, active, excluding: habitId) == nil ? nil
                : Int(NudgeSchedule.shared.freeMinute(
                    preferred: Int32(habit.reminderMinute), slots: active.map(\.slot), forUuid: habitId
                ))
            return .put(
                habit.with(archived: false, reminderMinute: moved, updatedAt: Clock.nowMs(now())), movedToMinute: moved
            )
        }
        if case .saved = edit {
            takeSelectionIfStale(habitId, wasActive: before)
            try reload()
        }
        return edit
    }

    private enum Change {
        case put(StoredHabit, movedToMinute: Int? = nil)
        /// Nothing to write: the edit's answer as it stands.
        case unwritten(Edit)
    }

    /// One habit re-read, decided on and put back whole in one transaction.
    private func change(_ habitId: String, _ decide: (StoredHabit, [StoredHabit]) -> Change) throws -> Edit {
        let edit: Edit = try writer.write { db, changes in
            guard let habit = try Habits.byId(db, habitId) else { return .missing }
            switch decide(habit, try Habits.active(db)) {
            case let .unwritten(edit): return edit
            case let .put(row, moved):
                try row.put(db)
                changes.add(.of(habits: [row]))
                return .saved(row, movedToMinute: moved)
            }
        }
        try reload()
        return edit
    }

    /// Stores `habitId` as the selection when, before it became active, the stored one named none of
    /// `wasActive`: the id left on the last habit archived, which would take the screen back on its
    /// restore.
    private func takeSelectionIfStale(_ habitId: String, wasActive: [StoredHabit]) {
        if HabitWrites.shared.takesSelection(selectedId: settings.selectedHabitId, activeHabits: wasActive) {
            settings.selectedHabitId = habitId
        }
    }

    private static func clash(_ minute: Int, _ active: [StoredHabit], excluding: String?) -> StoredHabit? {
        NudgeSchedule.shared.clashFor(minute: Int32(clamping: minute), slots: active.map(\.slot), forUuid: excluding)
            .flatMap { holder in active.first { $0.id == holder.habitUuid } }
    }
}

extension StoredHabit {
    /// The habit as its editor opens on it, an unnamed one with an empty name.
    var draft: HabitDraft { HabitDraft(name: name ?? "", minute: reminderMinute, snooze: snoozeMinutes) }
}

/// The shared draft in Swift's own number type.
extension HabitDraft {

    /// `snooze` nil is the default length, which a new habit starts on.
    convenience init(name: String, minute: Int, snooze: Int? = nil) {
        self.init(
            name: name, reminderMinute: Int32(minute),
            snoozeMinutes: snooze.map(Int32.init) ?? NudgeConfig.shared.DEFAULT_SNOOZE_MINUTES
        )
    }

    var minute: Int { Int(reminderMinute) }
    var snooze: Int { Int(snoozeMinutes) }
}
