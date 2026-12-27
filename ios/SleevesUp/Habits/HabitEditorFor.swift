import Shared
import SwiftUI

/// Which editor a habit sheet opens: a new habit's, or `habit`'s.
enum HabitEditorTarget: Identifiable {
    case new
    case edit(HabitRow)

    var id: String {
        switch self {
        case .new: return "new"
        case .edit(let habit): return "edit-\(habit.id)"
        }
    }
}

/// The habit editor sheet both the Habits screen and the switcher's sheet open: a new habit's on the
/// nearest free reminder time, or an existing habit's with Archive. What an archive did is said in
/// `notice`, the opener's toast. A habit it creates is shown on every tab when `selectsNew`, as one
/// added from the switcher's sheet is.
struct HabitEditorFor: View {

    let target: HabitEditorTarget
    let habits: HabitStore
    let settings: SettingsStore
    @Binding var notice: String?
    var selectsNew = false

    var body: some View {
        switch target {
        case .new:
            HabitEditorView(
                title: "New Habit",
                reminderMinute: habits.freeMinute(),
                problemFor: { HabitRules.shared.nameProblem(name: $0, activeHabits: habits.active, forId: nil) },
                minuteProblem: { ReminderText.taken(minute: $0, habits: habits, excluding: nil) },
                onSave: { name, minute, snooze in
                    recorded("HabitStore.create") { try habits.create(name: name, minute: minute, snoozeMinutes: snooze) }
                },
                onSaved: { created, on in
                    settings.setRemindersOn(on, for: created.id)
                    // Shown at once; nothing holds the selection, since the switcher opens on no session.
                    if selectsNew {
                        if recorded("HabitStore.select", { try habits.select(created.id) }) == nil { notice = HabitText.saveFailed }
                    }
                }
            )
        case .edit(let habit):
            HabitEditorView(
                title: "Edit Habit",
                initialName: habit.name ?? "",
                reminderOn: settings.remindersOn(habit.id),
                reminderMinute: habit.reminderMinute,
                snoozeMinutes: habit.snoozeMinutes,
                problemFor: {
                    HabitRules.shared.nameProblem(name: $0, activeHabits: habits.active, forId: habit.id)
                },
                minuteProblem: { ReminderText.taken(minute: $0, habits: habits, excluding: habit.id) },
                onSave: { name, minute, snooze in
                    recorded("HabitStore.edit") {
                        try habits.edit(habit.id, name: name, minute: minute, snoozeMinutes: snooze)
                    }
                },
                onSaved: { _, on in settings.setRemindersOn(on, for: habit.id) },
                archive: HabitEditorView.Archive(
                    refusal: { archiveRefusal(habit) },
                    perform: { archive(habit) }
                )
            )
        }
    }

    /// Why `habit` cannot be archived now, from the shared rule the write itself asks, worded as
    /// the refusal notice; nil while it can be.
    private func archiveRefusal(_ habit: HabitRow) -> String? {
        HabitWrites.shared.archiveRefusal(
            habitId: habit.id,
            runningHabitId: habits.runningHabitId
        )
        .flatMap { HabitText.archiveRefused($0, habit) }
    }

    private func archive(_ habit: HabitRow) {
        do {
            let result = try habits.archive(habit.id)
            notice = HabitText.archiveRefused(result, habit) ?? HabitText.archived(habit)
        } catch {
            Diagnostics.record("HabitStore.archive", error)
            notice = HabitText.saveFailed
        }
    }
}
