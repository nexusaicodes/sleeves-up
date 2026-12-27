import SwiftUI

/// A habit screen a tab asks its switcher to open: the Habits screen, a new habit's editor, or the
/// archived habits.
enum HabitDoor {
    case habits, new, archived
}

extension View {
    /// A tab's top bar: the selected habit's name as the switcher, which opens the habit sheet (pick
    /// the habit every tab shows, add one by New habit, or open the Habits screen by its gear, each
    /// opening over the tab once the sheet has gone). While a session runs it shows a lock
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
    /// What New habit or the gear asked for in the sheet, opened once the sheet is gone.
    @State private var afterSheet: HabitDoor?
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
            .sheet(isPresented: $choosing, onDismiss: enterIfAsked) {
                HabitSwitcherSheet(habits: habits, onPick: pick, onAdd: {
                    afterSheet = .new
                    choosing = false
                }, onManage: {
                    afterSheet = .habits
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

    private func enterIfAsked() {
        guard let door = afterSheet else { return }
        afterSheet = nil
        enter(door)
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

/// The switcher's sheet: **Habits** as a muted heading with a gear at its end, over one outlined card
/// of the active habits by name alone (no times, as the widget's picker), a filled tick at the end of
/// the shown one, and a last row, New habit. The gear opens the Habits screen, where a habit is edited
/// and the archived ones are. Nothing in it ranks or totals them.
private struct HabitSwitcherSheet: View {

    let habits: HabitStore
    let onPick: (StoredHabit) -> Void
    let onAdd: () -> Void
    let onManage: () -> Void

    @ScaledMetric(relativeTo: .subheadline) private var iconSize: CGFloat = Size.icon

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                header
                card
            }
            .padding(.horizontal, Spacing.gutter)
            .padding(.top, Spacing.l)
            .padding(.bottom, Spacing.s)
        }
        .scrollBounceBehavior(.basedOnSize)
        .fitsSheetToContent()
        .font(AppFont.bodyMedium)
        .screenBackground()
        .presentationDragIndicator(.visible)
    }

    private var header: some View {
        HStack(spacing: Spacing.m) {
            SectionHeader("Habits").accessibilityAddTraits(.isHeader)
            Spacer(minLength: 0)
            Button(action: onManage) {
                // The glyph ends on the card's edge, its target reaching in from there.
                icon("gearshape")
                    .frame(minWidth: Size.minTouchTarget, minHeight: Size.minTouchTarget, alignment: .trailing)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Manage habits")
            .accessibilityIdentifier("manageHabits")
        }
    }

    /// The habits and New habit as one card: an outline and no fill, a hairline between its rows.
    private var card: some View {
        let shape = RoundedRectangle(cornerRadius: Corner.surface)
        return VStack(spacing: 0) {
            ForEach(habits.active, id: \.id) { habit in
                habitRow(habit, shown: habit.id == habits.selected?.id)
                Rectangle().fill(Palette.outline.opacity(Opacity.divider)).frame(height: Size.hairline)
            }
            // Last, under the thumb: adding is one more row of the habits.
            Button(action: onAdd) {
                HStack(spacing: Spacing.m) {
                    icon("plus")
                    Text("New habit").foregroundStyle(Palette.ink)
                }
                .cardRow()
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("newHabit")
        }
        .clipShape(shape)
        .overlay { shape.strokeBorder(Palette.outline, lineWidth: Size.hairline) }
    }

    private func habitRow(_ habit: StoredHabit, shown: Bool) -> some View {
        Button {
            onPick(habit)
        } label: {
            HStack(spacing: Spacing.m) {
                Text(HabitText.name(habit)).foregroundStyle(Palette.ink)
                    .frame(maxWidth: .infinity, alignment: .leading)
                // Held in place on every row, so rows with and without the tick are as tall.
                icon("checkmark.circle.fill").opacity(shown ? 1 : 0)
            }
            .cardRow()
        }
        .buttonStyle(.plain)
        // VoiceOver hears the tick as the selected trait, so the label stays the name alone.
        .accessibilityAddTraits(shown ? .isSelected : [])
    }

    private func icon(_ name: String) -> some View {
        Image(systemName: name)
            .imageScale(.large)
            .foregroundStyle(Palette.ink)
            .frame(width: iconSize, height: iconSize)
            .accessibilityHidden(true)
    }
}

private extension View {
    /// A row of the card: its content 16 in from every edge, the whole of it the tap target.
    func cardRow() -> some View {
        frame(maxWidth: .infinity, alignment: .leading)
            .padding(Spacing.l)
            .contentShape(Rectangle())
    }
}
