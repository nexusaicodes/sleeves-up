import SwiftUI

extension View {
    /// A tab's top bar: the selected habit's name as the switcher, which opens the habit sheet (pick
    /// the habit every tab shows, or the gear on to Manage habits). While a session runs it shows a lock
    /// and says why it will not open. Every tab carries it. Setting `open` opens the Habits screen
    /// itself from elsewhere, as iOS Settings' link does.
    func habitSwitcher(_ habits: HabitStore, open: Binding<Bool> = .constant(false)) -> some View {
        modifier(HabitSwitcher(habits: habits, open: open))
    }
}

private struct HabitSwitcher: ViewModifier {

    let habits: HabitStore
    @Binding var open: Bool

    @State private var choosing = false
    @State private var managing = false
    /// Manage habits was tapped in the sheet: the Habits screen is pushed once the sheet is gone.
    @State private var manageAfterSheet = false
    @State private var notice: String?

    func body(content: Content) -> some View {
        content
            .toolbar { ToolbarItem(placement: .principal) { switcher } }
            .navigationBarTitleDisplayMode(.inline)
            .navigationDestination(isPresented: $managing) { HabitsView(habits: habits) }
            .sheet(isPresented: $choosing, onDismiss: manageIfAsked) {
                HabitSwitcherSheet(habits: habits, onPick: pick) {
                    manageAfterSheet = true
                    choosing = false
                }
            }
            .onChange(of: habits.isLocked) { _, locked in
                if locked { choosing = false }
            }
            .onChange(of: open, initial: true) { _, asked in
                guard asked else { return }
                open = false
                manage()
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
    }

    private var runningHabit: HabitRow? { habits.active.first { $0.id == habits.runningHabitId } }

    private func choose() {
        if habits.isLocked {
            notice = HabitText.switchLocked(runningHabit)
        } else {
            notice = nil
            choosing = true
        }
    }

    private func manage() {
        if habits.isLocked {
            notice = HabitText.switchLocked(runningHabit)
        } else {
            notice = nil
            managing = true
        }
    }

    private func manageIfAsked() {
        guard manageAfterSheet else { return }
        manageAfterSheet = false
        manage()
    }

    /// Shows `habit` on every tab and closes the sheet, staying on the current tab.
    private func pick(_ habit: HabitRow) {
        do {
            if try !habits.select(habit.id) { notice = HabitText.switchLocked(runningHabit) }
        } catch {
            notice = HabitText.saveFailed
        }
        choosing = false
    }

    private var switcher: some View {
        Button(action: choose) {
            HStack(spacing: Spacing.s) {
                Text(habits.selected.map(HabitText.name) ?? "").font(AppFont.titleLarge).lineLimit(1)
                Image(systemName: habits.isLocked ? "lock.fill" : "arrow.left.arrow.right").font(AppFont.bodySmall)
            }
            .opacity(habits.isLocked ? Opacity.muted : 1)
        }
        .accessibilityIdentifier("habitSwitcher")
        .accessibilityLabel("Habit: \(habits.selected.map(HabitText.name) ?? ""). Switch habit")
    }
}

/// The switcher's sheet, titled Habits: the active habits by name alone (no times, as the widget's
/// picker), the shown one checked, and a gear on to Manage habits. Nothing in it ranks or totals them.
private struct HabitSwitcherSheet: View {

    let habits: HabitStore
    let onPick: (HabitRow) -> Void
    let onManage: () -> Void

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(habits.active, id: \.id) { habit in
                        habitRow(habit, shown: habit.id == habits.selected?.id)
                    }
                }
                .rowOnPaper()
            }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                // Centred and large, as Android's sheet header, with Manage habits as its gear.
                ToolbarItem(placement: .principal) {
                    Text("Habits").font(AppFont.headlineSmall).foregroundStyle(Palette.ink)
                        .accessibilityAddTraits(.isHeader)
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(action: onManage) {
                        Image(systemName: "gearshape").foregroundStyle(Palette.ink)
                    }
                    .accessibilityLabel("Manage habits")
                    .accessibilityIdentifier("manageHabits")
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

    private func habitRow(_ habit: HabitRow, shown: Bool) -> some View {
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
            .contentShape(Rectangle())
        }
        // VoiceOver hears the check as the selected trait, so the label stays the name alone.
        .accessibilityAddTraits(shown ? .isSelected : [])
    }
}

private extension View {
    @ViewBuilder
    func hiddenUnless(_ visible: Bool) -> some View {
        if visible { self } else { hidden() }
    }
}
