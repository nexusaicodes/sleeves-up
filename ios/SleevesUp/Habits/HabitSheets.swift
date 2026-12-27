import Shared
import SwiftUI

/// A habit sheet a screen can ask for: the switcher's, a new habit's editor, a habit's editor, or the
/// archived habits.
enum HabitDoor: Identifiable {
    case switcher, new, archived
    case edit(StoredHabit)

    var id: String {
        switch self {
        case .switcher: return "switcher"
        case .new: return "new"
        case .archived: return "archived"
        case .edit(let habit): return "edit-\(habit.id)"
        }
    }
}

extension View {
    /// The habit sheets over this screen, one at a time; setting `open` opens one. What a sheet leads to
    /// (an editor, the archived habits, a restore) follows once it has gone. While a session runs none
    /// opens and a toast says why, and one starting closes the switcher's and the archived habits'.
    func habitSheets(_ habits: HabitStore, open: Binding<HabitDoor?>) -> some View {
        modifier(HabitSheets(habits: habits, open: open))
    }
}

private struct HabitSheets: ViewModifier {

    let habits: HabitStore
    @Binding var open: HabitDoor?

    @Environment(SettingsStore.self) private var settings
    @State private var sheet: HabitDoor?
    /// What was asked for in the sheet, done once the sheet is gone.
    @State private var afterSheet: (() -> Void)?
    @State private var notice: String?

    func body(content: Content) -> some View {
        content
            .sheet(item: $sheet, onDismiss: {
                let next = afterSheet
                afterSheet = nil
                next?()
            }, content: contents)
            .onChange(of: habits.isLocked) { _, locked in
                guard locked else { return }
                switch sheet {
                case .switcher, .archived:
                    afterSheet = nil
                    sheet = nil
                case .new, .edit, nil: break
                }
            }
            // As when another device restores the last one: nothing is left to show.
            .onChange(of: habits.archived.isEmpty) { _, none in
                if none, case .archived = sheet { sheet = nil }
            }
            .onChange(of: open?.id, initial: true) { _, _ in
                guard let asked = open else { return }
                open = nil
                enter(asked)
            }
            .toast($notice)
    }

    @ViewBuilder private func contents(_ door: HabitDoor) -> some View {
        switch door {
        case .switcher:
            HabitSwitcherSheet(
                habits: habits,
                onPick: pick,
                onEdit: { habit in close { enter(.edit(habit)) } },
                onAdd: { close { enter(.new) } },
                onArchived: { close { enter(.archived) } }
            )
        case .archived:
            ArchivedHabitsSheet(habits: habits) { habit in close { restore(habit) } }
        case .new:
            // A habit added here is shown, since this is where the shown habit is picked.
            HabitEditorFor(target: .new, habits: habits, settings: settings, notice: $notice, selectsNew: true)
        case .edit(let habit):
            HabitEditorFor(target: .edit(habit), habits: habits, settings: settings, notice: $notice)
        }
    }

    private func enter(_ door: HabitDoor) {
        if habits.isLocked {
            notice = HabitText.switchLocked(habits.running)
        } else {
            notice = nil
            sheet = door
        }
    }

    private func close(then next: @escaping () -> Void) {
        afterSheet = next
        sheet = nil
    }

    /// Shows `habit` on every tab and closes the sheet, staying on the current tab.
    private func pick(_ habit: StoredHabit) {
        do {
            if try !habits.select(habit.id) { notice = HabitText.switchLocked(habits.running) }
        } catch {
            Diagnostics.record("HabitStore.select", error)
            notice = HabitText.saveFailed
        }
        sheet = nil
    }

    private func restore(_ habit: StoredHabit) {
        do {
            switch try habits.restore(habit.id) {
            case let .saved(_, moved):
                notice = moved.map { HabitText.restoredTimeMoved(habit, minute: $0) } ?? HabitText.restored(habit)
            case .rejected: notice = HabitText.restoreRefused(habit)
            case .missing, .timeTaken: notice = HabitText.saveFailed
            }
        } catch {
            Diagnostics.record("HabitStore.restore", error)
            notice = HabitText.saveFailed
        }
    }
}
