import Shared
import SwiftUI

/// The Habits screen: managing the habits, never choosing which one is shown (the switcher's sheet
/// does that). Each active habit opens its editor (name, reminder, Archive); New habit adds one; the
/// Archived row, there while any habit is archived, opens the archived habits. Rows show names and
/// reminder times only: a figure per habit would rank them.
struct HabitsView: View {

    let habits: HabitStore

    @Environment(ReminderSettings.self) private var settings
    @State private var editing: EditorTarget?
    @State private var showingArchived = false
    @State private var notice: String?
    @ScaledMetric(relativeTo: .subheadline) private var iconSize: CGFloat = Size.icon

    private enum EditorTarget: Identifiable {
        case new
        case edit(HabitRow)
        var id: String {
            switch self {
            case .new: return "new"
            case .edit(let habit): return "edit-\(habit.id)"
            }
        }
    }

    var body: some View {
        List {
            Section {
                ForEach(habits.active, id: \.id) { habit in
                    activeRow(habit)
                }
            }
            .rowOnPaper()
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
        .safeAreaInset(edge: .bottom) {
            if let notice {
                Toast(text: notice)
                    .task(id: notice) {
                        try? await Task.sleep(for: .seconds(4))
                        self.notice = nil
                    }
            }
        }
        .sheet(item: $editing) { target in editor(for: target) }
    }

    private func activeRow(_ habit: HabitRow) -> some View {
        Button {
            editing = .edit(habit)
        } label: {
            row(
                title: HabitText.name(habit),
                caption: ReminderText.summary(on: settings.isOn(habit.uuid), minute: settings.minute(habit.uuid))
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

    @ViewBuilder
    private func editor(for target: EditorTarget) -> some View {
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
            runningHabitId: habits.runningHabitId.map { KotlinLong(value: $0) },
            activeHabits: habits.active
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
