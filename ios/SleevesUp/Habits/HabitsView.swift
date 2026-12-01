import Shared
import SwiftUI

/// The Habits screen: one list for choosing, adding, renaming, timing, archiving and restoring.
/// Tapping a row shows that habit and returns once the write has landed. Rows show names and
/// reminder times only: a figure per habit would rank them. Edit and Archive sit behind a swipe (and
/// a long press); the first time the screen opens, the first row slides aside once to show them.
struct HabitsView: View {

    let habits: HabitStore

    @Environment(\.dismiss) private var dismiss
    @Environment(ReminderSettings.self) private var settings
    @Environment(SeenPrompts.self) private var prompts
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var peek: CGFloat = 0
    @State private var editing: EditorTarget?
    @State private var notice: String?

    private enum EditorTarget: Identifiable {
        case new
        case rename(HabitRow)
        var id: String {
            switch self {
            case .new: return "new"
            case .rename(let habit): return "rename-\(habit.id)"
            }
        }
    }

    var body: some View {
        List {
            Section {
                ForEach(habits.active, id: \.id) { habit in
                    activeRow(habit, peek: habit.id == habits.active.first?.id ? peek : 0)
                }
            }
            .rowOnPaper()
            if !habits.archived.isEmpty {
                Section {
                    ForEach(habits.archived, id: \.id) { habit in
                        archivedRow(habit)
                    }
                } header: {
                    SectionHeader("Archived")
                } footer: {
                    Text("Archived habits keep their records and send no reminders.")
                        .font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted)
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
        .task { await playSwipeHint() }
    }

    /// Slides the first row aside once to show the swipe actions behind it, then back, and records
    /// that it played. Under Reduce Motion or VoiceOver (which offers the actions itself) it neither
    /// plays nor records, so it stays owed.
    private func playSwipeHint() async {
        guard !prompts.habitsSwipeHintSeen, !reduceMotion, !UIAccessibility.isVoiceOverRunning,
              !habits.active.isEmpty else { return }
        try? await Task.sleep(for: .milliseconds(600))
        guard !Task.isCancelled else { return }
        prompts.markHabitsSwipeHintSeen()
        withAnimation(.smooth(duration: 0.45)) { peek = swipeHintWidth }
        try? await Task.sleep(for: .milliseconds(1100))
        withAnimation(.smooth(duration: 0.45)) { peek = 0 }
    }

    private func activeRow(_ habit: HabitRow, peek: CGFloat) -> some View {
        Button {
            select(habit)
        } label: {
            SwipeHint(peek: peek) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(HabitText.name(habit)).font(AppFont.bodyLarge).foregroundStyle(Palette.ink)
                        Text(ReminderText.summary(on: settings.isOn(habit.uuid), minute: settings.minute(habit.uuid)))
                            .font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted)
                    }
                    Spacer()
                    if habit.id == habits.selected?.id {
                        Text("Showing").font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted)
                    }
                }
            }
        }
        .accessibilityHint("Show this habit")
        .swipeActions {
            Button("Archive") { archive(habit) }.tint(Palette.archiveAction)
            Button("Edit") { editing = .rename(habit) }.tint(Palette.editAction)
        }
        .contextMenu {
            Button("Edit") { editing = .rename(habit) }
            Button("Archive") { archive(habit) }
        }
    }

    private func archivedRow(_ habit: HabitRow) -> some View {
        HStack {
            Text(HabitText.name(habit)).font(AppFont.bodyLarge).foregroundStyle(Palette.inkMuted)
            Spacer()
            Button("Restore") { restore(habit) }.buttonStyle(.ghost)
        }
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
        case .rename(let habit):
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
                }
            )
        }
    }

    private func select(_ habit: HabitRow) {
        do {
            if try habits.select(habit.id) {
                dismiss()
            } else {
                notice = HabitText.switchLocked(habits.active.first { $0.id == habits.runningHabitId })
            }
        } catch {
            notice = HabitText.saveFailed
        }
    }

    private func archive(_ habit: HabitRow) {
        do {
            let result = try habits.archive(habit.id)
            notice = HabitText.archiveRefused(result, habit) ?? HabitText.archived(habit)
        } catch {
            notice = HabitText.saveFailed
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

/// How far the swipe hint slides a row: room for its two action tiles.
private let swipeHintWidth: CGFloat = 148

/// A row's content slid `peek` points towards the leading edge, with the swipe actions' Edit and
/// Archive drawn in from the trailing edge in their own colours: the hint that a row can be swiped.
/// At zero it draws the content alone.
private struct SwipeHint<Content: View>: View {

    let peek: CGFloat
    @ViewBuilder let content: Content

    var body: some View {
        // Leading and trailing paddings rather than offsets, so the slide mirrors under right to
        // left, where iOS puts the swipe actions on the left.
        ZStack(alignment: .trailing) {
            content.padding(.leading, -peek).padding(.trailing, peek)
            if peek > 0 {
                HStack(spacing: 6) {
                    tile("Edit", Palette.editAction)
                    tile("Archive", Palette.archiveAction)
                }
                .frame(width: swipeHintWidth)
                .padding(.trailing, peek - swipeHintWidth)
                .accessibilityHidden(true)
            }
        }
        .clipped()
    }

    private func tile(_ title: LocalizedStringKey, _ fill: Color) -> some View {
        Text(title)
            .font(AppFont.bodyMediumEmphasis)
            .foregroundStyle(.white)
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(fill, in: RoundedRectangle(cornerRadius: Corner.tile))
    }
}

