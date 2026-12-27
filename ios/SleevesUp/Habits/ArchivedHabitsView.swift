import Shared
import SwiftUI

/// The archived habits, reached from the Habits screen's Archived row, and from Check-In while every
/// habit is archived: each by name with Restore. It returns once the last is restored, when there is
/// nothing left to show, and once the first is restored with none active, which is what it was opened
/// for. Its notices are its opener's, so one about the last restore is still read there.
struct ArchivedHabitsView: View {

    let habits: HabitStore
    @Binding var notice: String?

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
        // One change for both, so a restore that is the last and the first at once leaves only once.
        .onChange(of: Emptied(habits)) { was, now in
            if now.archived || (was.active && !now.active) { dismiss() }
        }
    }

    /// Which of the two lists hold nothing.
    private struct Emptied: Equatable {
        let active: Bool
        let archived: Bool

        @MainActor
        init(_ habits: HabitStore) {
            active = habits.active.isEmpty
            archived = habits.archived.isEmpty
        }
    }

    private func restore(_ habit: StoredHabit) {
        do {
            switch try habits.restore(habit.id) {
            case let .saved(_, moved):
                notice = moved.map { HabitText.restoredTimeMoved(habit, minute: $0) }
            case .rejected: notice = HabitText.restoreRefused(habit)
            case .missing, .timeTaken: notice = HabitText.saveFailed
            }
        } catch {
            Diagnostics.record("HabitStore.restore", error)
            notice = HabitText.saveFailed
        }
    }
}
