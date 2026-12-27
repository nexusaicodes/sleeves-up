import Shared
import SwiftUI

/// The Habits screen: managing the habits, never choosing which one is shown (the switcher's sheet
/// does that). Each active habit opens its editor (name, reminder, Archive); New habit adds one; the
/// Archived row, there while any habit is archived, opens the archived habits. Rows show names and
/// reminder times only: a figure per habit would rank them.
struct HabitsView: View {

    let habits: HabitStore

    @Environment(SettingsStore.self) private var settings
    @State private var editing: HabitEditorTarget?
    @State private var showingArchived = false
    @State private var notice: String?
    @ScaledMetric(relativeTo: .subheadline) private var iconSize: CGFloat = Size.icon

    var body: some View {
        List {
            if !habits.active.isEmpty {
                Section {
                    ForEach(habits.active, id: \.id) { habit in
                        activeRow(habit)
                    }
                }
                .rowOnPaper()
            }
            if !habits.archived.isEmpty {
                Section {
                    Button { showingArchived = true } label: {
                        row(title: String(app: "Archived"), caption: HabitText.habitCount(habits.archived.count), icon: "archivebox")
                    }
                    .accessibilityIdentifier("archivedHabits")
                }
                .rowOnPaper()
            }
        }
        .screenBackground()
        .navigationTitle("Habits")
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Button { editing = .new } label: { Label("New habit", systemImage: "plus") }
            }
        }
        .navigationDestination(isPresented: $showingArchived) { ArchivedHabitsView(habits: habits, notice: $notice) }
        .toast($notice)
        .sheet(item: $editing) { target in
            HabitEditorFor(target: target, habits: habits, settings: settings, notice: $notice)
        }
    }

    private func activeRow(_ habit: StoredHabit) -> some View {
        Button {
            editing = .edit(habit)
        } label: {
            row(
                title: HabitText.name(habit),
                caption: ReminderText.summary(on: settings.remindersOn(habit.id), minute: habit.reminderMinute)
            )
        }
        .accessibilityHint("Edit habit")
    }

    /// A row's title over its muted caption, with the chevron promising the screen it opens, led by
    /// `icon` in ink where the row has one (Archived; a habit's row never does).
    private func row(title: String, caption: String, icon: String? = nil) -> some View {
        HStack(spacing: Spacing.m) {
            if let icon {
                Image(systemName: icon)
                    .font(.system(size: iconSize))
                    .foregroundStyle(Palette.ink)
                    .frame(width: iconSize)
                    .accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: 0) {
                Text(title).font(AppFont.bodyMedium).foregroundStyle(Palette.ink)
                Text(caption).font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted)
            }
            Spacer()
            DisclosureChevron()
        }
        .contentShape(Rectangle())
    }
}
