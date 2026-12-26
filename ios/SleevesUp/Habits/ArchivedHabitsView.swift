import Shared
import SwiftUI

/// The archived habits, reached from the Habits screen's Archived row: each by name with Restore.
/// Once the last is restored there is nothing left to show, so it returns to the Habits screen. Its
/// notices are the Habits screen's, so one about the last restore is still read there. `onRestored`
/// hears each restore that saved: the start-over page's list opens the app on Check-In with it.
struct ArchivedHabitsView: View {

    let habits: HabitStore
    @Binding var notice: String?
    var onRestored: (() -> Void)?

    @Environment(\.dismiss) private var dismiss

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
        .toast($notice)
        .onChange(of: habits.archived.isEmpty) { _, empty in
            if empty { dismiss() }
        }
    }

    private func restore(_ habit: HabitRow) {
        do {
            switch try habits.restore(habit.id) {
            case let .saved(_, moved):
                notice = moved.map { HabitText.restoredTimeMoved(habit, minute: $0) }
                onRestored?()
            case .rejected: notice = HabitText.restoreRefused(habit)
            case .missing, .timeTaken: notice = HabitText.saveFailed
            }
        } catch {
            notice = HabitText.saveFailed
        }
    }
}
