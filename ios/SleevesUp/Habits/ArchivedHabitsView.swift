import Shared
import SwiftUI

/// The archived habits, reached from the Habits screen's Archived row: each by name with Restore.
/// Once the last is restored there is nothing left to show, so it returns to the Habits screen. Its
/// notices are the Habits screen's, so one about the last restore is still read there.
struct ArchivedHabitsView: View {

    let habits: HabitStore
    @Binding var notice: String?

    @Environment(\.dismiss) private var dismiss
    @Environment(ReminderSettings.self) private var settings

    var body: some View {
        List {
            Section {
                ForEach(habits.archived, id: \.id) { habit in
                    // The name in ink, as any habit's. Restore's own 48 sets the row's height, with no
                    // row inset above or below it, and the end inset of 12 brings Restore's label level
                    // with other rows' trailing content.
                    HStack {
                        Text(HabitText.name(habit)).font(AppFont.bodyMedium).foregroundStyle(Palette.ink)
                        Spacer()
                        Button("Restore") { restore(habit) }.buttonStyle(.ghost)
                    }
                    .listRowInsets(EdgeInsets(top: 0, leading: Spacing.l, bottom: 0, trailing: Spacing.m))
                }
            } header: {
                Text("Archived habits keep their records and send no reminders.")
                    .font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted).textCase(nil)
            }
            .rowOnPaper()
        }
        .screenBackground()
        .navigationTitle("Archived")
        .safeAreaInset(edge: .bottom) {
            if let notice {
                Toast(text: notice)
                    .task(id: notice) {
                        try? await Task.sleep(for: .seconds(4))
                        self.notice = nil
                    }
            }
        }
        .onChange(of: habits.archived.isEmpty) { _, empty in
            if empty { dismiss() }
        }
    }

    /// Brings a habit back. When another active habit has taken its reminder minute meanwhile, the
    /// restored habit moves to the nearest free time before it is unarchived, so the reconcile never
    /// moves the habit that kept the minute, and the move is undone when the restore is refused.
    private func restore(_ habit: HabitRow) {
        let active = habits.active.map(\.uuid)
        let stored = settings.minute(habit.uuid)
        let moved = settings.clash(minute: stored, among: active, excluding: habit.uuid) == nil
            ? nil : settings.freeMinute(near: stored, among: active, excluding: habit.uuid)
        if let moved { settings.setMinute(moved, for: habit.uuid) }
        let undoMove = { if moved != nil { settings.setMinute(stored, for: habit.uuid) } }
        do {
            switch try habits.restore(habit.id) {
            case .saved: notice = moved.map { HabitText.restoredTimeMoved(habit, minute: $0) }
            case .rejected:
                undoMove()
                notice = HabitText.restoreRefused(habit)
            case .missing:
                undoMove()
                notice = HabitText.missing
            }
        } catch {
            undoMove()
            notice = HabitText.saveFailed
        }
    }
}
