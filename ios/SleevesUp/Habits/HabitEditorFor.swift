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
    let settings: ReminderSettings
    @Binding var notice: String?
    var selectsNew = false

    var body: some View {
        switch target {
        case .new:
            HabitEditorView(
                title: "New Habit",
                reminderMinute: settings.freeMinute(among: habits.active.map(\.uuid)),
                problemFor: { HabitRules.shared.nameProblem(name: $0, activeHabits: habits.active, forId: nil) },
                minuteProblem: { ReminderText.taken(minute: $0, active: habits.active, excluding: nil, settings: settings) },
                onSave: { try? habits.create(name: $0) },
                onSaved: { on, minute, snooze in
                    // Created last, so it is the newest active habit.
                    guard let created = habits.active.max(by: { $0.id < $1.id }) else { return }
                    settings.setMinute(minute, for: created.uuid)
                    settings.setSnoozeMinutes(snooze, for: created.uuid)
                    settings.setOn(on, for: created.uuid)
                    // Shown at once; nothing holds the selection, since the switcher opens on no session.
                    if selectsNew {
                        do { _ = try habits.select(created.id) } catch { notice = HabitText.saveFailed }
                    }
                }
            )
        case .edit(let habit):
            HabitEditorView(
                title: "Edit Habit",
                initialName: habit.name ?? "",
                reminderOn: settings.isOn(habit.uuid),
                reminderMinute: settings.minute(habit.uuid),
                snoozeMinutes: settings.snoozeMinutes(habit.uuid),
                problemFor: {
                    HabitRules.shared.nameProblem(name: $0, activeHabits: habits.active, forId: KotlinLong(value: habit.id))
                },
                minuteProblem: {
                    ReminderText.taken(minute: $0, active: habits.active, excluding: habit.uuid, settings: settings)
                },
                onSave: { try? habits.rename(habit.id, to: $0) },
                onSaved: { on, minute, snooze in
                    settings.setMinute(minute, for: habit.uuid)
                    settings.setSnoozeMinutes(snooze, for: habit.uuid)
                    settings.setOn(on, for: habit.uuid)
                },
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
            runningHabitId: habits.runningHabitId.map { KotlinLong(value: $0) }
        )
        .flatMap { HabitText.archiveRefused($0, habit) }
    }

    private func archive(_ habit: HabitRow) {
        do {
            let result = try habits.archive(habit.id)
            notice = HabitText.archiveRefused(result, habit) ?? HabitText.archived(habit)
        } catch {
            notice = HabitText.saveFailed
        }
    }
}
