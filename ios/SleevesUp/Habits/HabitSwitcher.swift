import SwiftUI

/// A habit screen a tab asks its switcher to open: the Habits screen, a new habit's editor, or the
/// archived habits.
enum HabitDoor {
    case habits, new, archived
}

extension View {
    /// A tab's top bar: the selected habit's name as the switcher, which opens the habit sheet (pick
    /// the habit every tab shows, edit one by its pencil, or add one by New habit, each editor opening
    /// over the tab once the sheet has gone). While a session runs it shows a lock
    /// and says why it will not open. Every tab carries it. Setting `open` opens one of its screens
    /// from elsewhere, as iOS Settings' link does the Habits screen. A `title` stands in the switcher's
    /// place: Check-In's, while there is no habit to check in to.
    func habitSwitcher(
        _ habits: HabitStore, open: Binding<HabitDoor?> = .constant(nil), title: String? = nil
    ) -> some View {
        modifier(HabitSwitcher(habits: habits, open: open, title: title))
    }
}

private struct HabitSwitcher: ViewModifier {

    let habits: HabitStore
    @Binding var open: HabitDoor?
    let title: String?

    @Environment(SettingsStore.self) private var settings
    @State private var choosing = false
    @State private var managing = false
    @State private var restoring = false
    /// The editor a pencil or New habit asked for in the sheet, opened once the sheet is gone.
    @State private var editAfterSheet: HabitEditorTarget?
    @State private var editing: HabitEditorTarget?
    @State private var notice: String?

    func body(content: Content) -> some View {
        content
            .toolbar {
                if title == nil { ToolbarItem(placement: .principal) { switcher } }
            }
            .navigationTitle(title ?? "")
            .navigationBarTitleDisplayMode(.inline)
            .navigationDestination(isPresented: $managing) { HabitsView(habits: habits) }
            .navigationDestination(isPresented: $restoring) { ArchivedHabitsView(habits: habits, notice: $notice) }
            .sheet(isPresented: $choosing, onDismiss: editIfAsked) {
                HabitSwitcherSheet(habits: habits, onPick: pick, onEdit: { habit in
                    editAfterSheet = .edit(habit)
                    choosing = false
                }, onAdd: {
                    editAfterSheet = .new
                    choosing = false
                })
            }
            // A habit added here is shown, since this is where the shown habit is picked.
            .sheet(item: $editing) { target in
                HabitEditorFor(target: target, habits: habits, settings: settings, notice: $notice, selectsNew: true)
            }
            .onChange(of: habits.isLocked) { _, locked in
                if locked { choosing = false }
            }
            .onChange(of: open, initial: true) { _, asked in
                guard let asked else { return }
                open = nil
                enter(asked)
            }
            .toast($notice)
    }

    private func choose() {
        if habits.isLocked {
            notice = HabitText.switchLocked(habits.running)
        } else {
            notice = nil
            choosing = true
        }
    }

    private func enter(_ door: HabitDoor) {
        if habits.isLocked {
            notice = HabitText.switchLocked(habits.running)
        } else {
            notice = nil
            switch door {
            case .habits: managing = true
            case .new: editing = .new
            case .archived: restoring = true
            }
        }
    }

    private func editIfAsked() {
        guard let target = editAfterSheet else { return }
        editAfterSheet = nil
        editing = target
    }

    /// Shows `habit` on every tab and closes the sheet, staying on the current tab.
    private func pick(_ habit: StoredHabit) {
        do {
            if try !habits.select(habit.id) { notice = HabitText.switchLocked(habits.running) }
        } catch {
            Diagnostics.record("HabitStore.select", error)
            notice = HabitText.saveFailed
        }
        choosing = false
    }

    private var switcher: some View {
        Button(action: choose) {
            HStack(spacing: Spacing.s) {
                Text(habits.selected.map(HabitText.name) ?? "").font(AppFont.titleLarge).lineLimit(1)
                // A down chevron: the title opens a choice, as a photo album's or an account's does.
                Image(systemName: habits.isLocked ? "lock.fill" : "chevron.down").font(AppFont.bodySmall)
            }
            .opacity(habits.isLocked ? Opacity.muted : 1)
        }
        .accessibilityIdentifier("habitSwitcher")
        .accessibilityLabel("Habit: \(habits.selected.map(HabitText.name) ?? ""). Switch habit")
    }
}

/// The switcher's sheet, titled Habits: the active habits by name alone (no times, as the widget's
/// picker), the shown one checked, each with a pencil at its end that edits it, as Wi-Fi's info
/// button details a network, and a last row, New habit, that adds one, as Reminders ends its lists
/// with Add List. Archived habits and the Habits screen are in Settings. Nothing in it ranks or totals
/// them.
private struct HabitSwitcherSheet: View {

    let habits: HabitStore
    let onPick: (StoredHabit) -> Void
    let onEdit: (StoredHabit) -> Void
    let onAdd: () -> Void

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(habits.active, id: \.id) { habit in
                        habitRow(habit, shown: habit.id == habits.selected?.id)
                    }
                    // Last, under the thumb, its plus in the checks' column and its label in the names'.
                    Button(action: onAdd) {
                        Label {
                            Text("New habit").foregroundStyle(Palette.ink)
                        } icon: {
                            Image(systemName: "plus").foregroundStyle(Palette.ink)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                    .accessibilityIdentifier("newHabit")
                }
                .rowOnPaper()
            }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                // Centred and large, as Android's sheet header.
                ToolbarItem(placement: .principal) {
                    Text("Habits").font(AppFont.headlineSmall).foregroundStyle(Palette.ink)
                        .accessibilityAddTraits(.isHeader)
                }
            }
            .contentMargins(.horizontal, Spacing.gutter, for: .scrollContent)
            .fitsSheetToContent()
            .screenBackground()
        }
        .font(AppFont.bodyMedium)
        .screenBackground()
        .presentationDragIndicator(.visible)
    }

    /// The habit's name, picking it, and its pencil at the end, editing it: two buttons in one row,
    /// each borderless so a tap takes only its own (a list row otherwise fires every button in it).
    private func habitRow(_ habit: StoredHabit, shown: Bool) -> some View {
        HStack(spacing: Spacing.m) {
            Button {
                onPick(habit)
            } label: {
                Label {
                    Text(HabitText.name(habit)).foregroundStyle(Palette.ink)
                } icon: {
                    // Held in place on every row, so the names stay aligned whichever is checked.
                    Image(systemName: "checkmark").foregroundStyle(Palette.ink).hiddenUnless(shown)
                        .accessibilityHidden(true)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.borderless)
            // VoiceOver hears the check as the selected trait, so the label stays the name alone.
            .accessibilityAddTraits(shown ? .isSelected : [])
            Button {
                onEdit(habit)
            } label: {
                // At the large scale, since the diagonal glyph draws smaller than the check beside it.
                Image(systemName: "pencil").imageScale(.large).foregroundStyle(Palette.ink)
                    .frame(minWidth: Size.minTouchTarget, minHeight: Size.minTouchTarget)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.borderless)
            .accessibilityLabel("Edit habit")
            .accessibilityIdentifier("editHabit")
        }
    }
}

private extension View {
    @ViewBuilder
    func hiddenUnless(_ visible: Bool) -> some View {
        if visible { self } else { hidden() }
    }
}
